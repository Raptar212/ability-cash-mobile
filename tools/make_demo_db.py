"""Демо-база Cashbook: 3 счёта (UAH/USD/EUR), доходы на 2 статьи, 15–20 расходов на 4 статьи.

Операции — за 90 дней до сегодня. Загрузка в приложение — «Данные → Импорт копии базы».

    python tools/make_demo_db.py testdata/cashbook-demo.db
"""
import datetime as dt
import json
import random
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
sys.path.insert(0, str(ROOT / "tools"))
from cash_to_cashbook import empty_cashbook  # noqa: E402

out = Path(sys.argv[1])
out.unlink(missing_ok=True)
db = empty_cashbook(out)
random.seed(42)

for code, name in [("UAH", "Гривна"), ("USD", "Доллар"), ("EUR", "Евро")]:
    db.execute("INSERT INTO currencies (code, name, precision) VALUES (?, ?, 2)", (code, name))
cur = {c: i for i, c in db.execute("SELECT id, code FROM currencies")}


def tree(nodes, parent, kind):
    for n in nodes:
        cid = db.execute("INSERT INTO categories (name, parentId, kind, comment, deleted) VALUES (?, ?, ?, '', 0)",
                         (n["name"], parent, kind)).lastrowid
        tree(n["children"], cid, kind)


cats = json.loads((ROOT / "android/app/src/main/assets/categories.json").read_text(encoding="utf-8"))
tree(cats["income"], None, "INCOME")
tree(cats["expense"], None, "EXPENSE")
cat = {n: i for i, n in db.execute("SELECT id, name FROM categories WHERE parentId IS NULL")}

acc = {}
for name, code, start in [("Карта ПриватБанк", "UAH", 600000000), ("Наличные доллары", "USD", 8000000), ("Счёт в евро", "EUR", 5000000)]:
    acc[name] = (db.execute("INSERT INTO accounts (name, currencyId, startingBalance, comment, archived) VALUES (?, ?, ?, '', 0)",
                            (name, cur[code], start)).lastrowid, code)
RATE = {"UAH": 1, "USD": 41.5, "EUR": 45.2}
today = dt.date.today()
pos = {}


def op(day, account, amount, category, comment, income=False):
    if day > today:  # зарплата/подработка текущего месяца ещё не пришла
        return
    amount *= 100  # копейки → Money (×10000)
    aid, code = acc[account]
    base = None if code == "UAH" else round(amount * RATE[code])
    p = pos[day] = pos.get(day, -1) + 1
    side = ("incomeAccountId", "incomeAmount") if income else ("expenseAccountId", "expenseAmount")
    db.execute(f"INSERT INTO operations (date, position, {side[0]}, {side[1]}, categoryId, comment, createdAt, baseAmount)"
               " VALUES (?, ?, ?, ?, ?, ?, ?, ?)",
               (day.toordinal() - dt.date(1970, 1, 1).toordinal(), p, aid, amount, cat[category], comment,
                int(dt.datetime.combine(day, dt.time(12)).timestamp()) + p, base))


# Доходы: зарплата в гривне, подработка в долларах и евро
for m in range(3):
    d = today.replace(day=1) - dt.timedelta(days=30 * m)
    op(d.replace(day=5), "Карта ПриватБанк", 4500000, "Зарплата", "Зарплата", income=True)
    op(d.replace(day=18), "Наличные доллары" if m % 2 == 0 else "Счёт в евро", 40000 + 5000 * m, "Подработка", "Фриланс", income=True)

EXPENSES = {
    "Продукты": (["АТБ", "Сільпо", "Рынок", "Новус", "Фора"], 15000, 120000),
    "Кафе и рестораны": (["Кофе", "Обед", "Пицца", "Суши", "Ужин с друзьями"], 6000, 90000),
    "Транспорт": (["Метро", "Такси Uklon", "Бензин", "Bolt", "Маршрутка"], 1000, 150000),
    "Жильё": (["Коммуналка", "Интернет", "Хозтовары", "Ремонт крана", "Аренда"], 30000, 900000),
}
for category, (comments, lo, hi) in EXPENSES.items():
    for _ in range(random.randint(15, 20)):
        day = today - dt.timedelta(days=random.randint(0, 89))
        r = random.random()
        if r < 0.75:
            op(day, "Карта ПриватБанк", random.randrange(lo, hi, 100), category, random.choice(comments))
        else:
            account = "Наличные доллары" if r < 0.9 else "Счёт в евро"
            op(day, account, max(100, round(random.randrange(lo, hi, 100) / RATE[acc[account][1]], -2)), category, random.choice(comments))

db.commit()
for row in db.execute("SELECT c.name, COUNT(*) FROM operations o JOIN categories c ON c.id = o.categoryId GROUP BY c.name"):
    print(*row)
for row in db.execute("SELECT a.name, (a.startingBalance + IFNULL((SELECT SUM(incomeAmount) FROM operations WHERE incomeAccountId=a.id),0)"
                      " - IFNULL((SELECT SUM(expenseAmount) FROM operations WHERE expenseAccountId=a.id),0)) / 10000.0 FROM accounts a"):
    print(*row)
print(db.execute("PRAGMA integrity_check").fetchone()[0])
db.close()
