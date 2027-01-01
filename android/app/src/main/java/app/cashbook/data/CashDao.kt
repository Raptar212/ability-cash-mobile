package app.cashbook.data

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

/** Базовая валюта — первая по id (UAH засевается первой). */
private const val BASE_CODE = "(SELECT code FROM currencies ORDER BY id LIMIT 1)"

@Dao
interface CashDao {
    @Insert suspend fun insertCurrency(currency: Currency): Long
    /** В порядке засева (как в `.cash`): первая — валюта по умолчанию для нового счёта. */
    @Query("SELECT * FROM currencies ORDER BY id") fun currencies(): Flow<List<Currency>>

    @Insert(onConflict = OnConflictStrategy.IGNORE) suspend fun insertCurrencyIfAbsent(currency: Currency): Long
    @Query("SELECT COALESCE(MAX(position), 0) FROM currencies") suspend fun maxCurrencyPosition(): Int
    @Query("SELECT id FROM currencies WHERE code = :code") suspend fun currencyId(code: String): Long?

    /** Завести валюту (если её ещё нет) последней в порядке; id — новой или уже заведённой. */
    @Transaction
    suspend fun addCurrency(code: String, name: String, precision: Int): Long {
        currencyId(code)?.let { return it }
        return insertCurrencyIfAbsent(Currency(code = code, name = name, precision = precision, position = maxCurrencyPosition() + 1))
    }

    /** Отметить главной [id], с остальных отметка снимается. */
    @Query("UPDATE currencies SET main = (id = :id)") suspend fun setMainCurrency(id: Long)

    @Query("UPDATE currencies SET position = :position WHERE id = :id") suspend fun setCurrencyPosition(id: Long, position: Int)

    /** Порядок валют — [ids] сверху вниз. */
    @Transaction
    suspend fun setCurrencyOrder(ids: List<Long>) = ids.forEachIndexed { i, id -> setCurrencyPosition(id, i) }

    @Query(
        """
        SELECT f.code AS fromCode, t.code AS toCode, r.value AS value
        FROM rates r JOIN currencies f ON f.id = r.fromId JOIN currencies t ON t.id = r.toId
        """
    )
    fun rates(): Flow<List<PairRate>>

    @Query("DELETE FROM rates WHERE (fromId = :a AND toId = :b) OR (fromId = :b AND toId = :a)")
    suspend fun deleteRate(a: Long, b: Long)
    @Insert suspend fun insertRate(rate: CurrencyRate)

    /** Записать курсы пар одной транзакцией: прежний курс пары (любого направления) заменяется, value 0 — курс убран. */
    @Transaction
    suspend fun saveRates(changes: List<CurrencyRate>) {
        for (r in changes) {
            deleteRate(r.fromId, r.toId)
            if (r.value > 0) insertRate(r)
        }
    }

    @Insert suspend fun insertAccount(account: Account): Long
    /** Счёт не удаляется (на него ссылаются операции) — только `archived = true`. */
    @Update suspend fun updateAccount(account: Account)
    @Query("SELECT * FROM accounts WHERE archived = 0 ORDER BY name") fun accounts(): Flow<List<Account>>
    @Query("SELECT * FROM accounts WHERE id = :id") suspend fun account(id: Long): Account?
    @Query("SELECT * FROM accounts WHERE archived = 1 ORDER BY name") fun archivedAccounts(): Flow<List<Account>>

    /** Сколько операций ссылается на статьи [ids] — статью с операциями не удаляем. */
    @Query("SELECT COUNT(*) FROM operations WHERE categoryId IN (:ids)") suspend fun countOperations(ids: List<Long>): Int

    /** Пометить статьи [ids] удалёнными (статья и все её подстатьи) одной транзакцией. */
    @Query("UPDATE categories SET deleted = 1 WHERE id IN (:ids)") suspend fun deleteCategories(ids: List<Long>)

    @Insert suspend fun insertCategory(category: Category): Long
    @Update suspend fun updateCategory(category: Category)

    @Query("SELECT * FROM limits") fun limits(): Flow<List<CategoryLimit>>
    @Upsert suspend fun saveLimit(limit: CategoryLimit)
    @Query("DELETE FROM limits WHERE categoryId = :categoryId") suspend fun deleteLimit(categoryId: Long)

    /** Статья вместе с лимитом одной транзакцией; [limit] null — без лимита. */
    @Transaction
    suspend fun saveCategory(category: Category, limit: CategoryLimit?) {
        updateCategory(category)
        if (limit == null) deleteLimit(category.id) else saveLimit(limit)
    }

    @Query("UPDATE accounts SET color = :color WHERE id = :id") suspend fun setAccountColor(id: Long, color: Int?)

    /**
     * «Настройка приложения» → «Применить»: только изменённое, одной транзакцией. [main] и [order] null —
     * без изменений; [limits] — статья и новый лимит, null — убрать. [added] — новые валюты с временными id:
     * те же id в остальных параметрах заменяются настоящими. [rates] — как в [saveRates].
     */
    @Transaction
    suspend fun saveSettings(
        main: Long?, order: List<Long>?, colors: Map<Long, Int?>, limits: Map<Long, CategoryLimit?>,
        added: List<Currency>, rates: List<CurrencyRate>,
    ) {
        val ids = added.associate { it.id to addCurrency(it.code, it.name, it.precision) }
        fun real(id: Long) = ids[id] ?: id
        if (main != null) setMainCurrency(real(main))
        if (order != null) setCurrencyOrder(order.map(::real))
        saveRates(rates.map { it.copy(fromId = real(it.fromId), toId = real(it.toId)) })
        for ((id, color) in colors) setAccountColor(id, color)
        for ((id, limit) in limits) if (limit == null) deleteLimit(id) else saveLimit(limit.copy(currencyId = real(limit.currencyId)))
    }

    /** Все уровни дерева одного вида, в порядке `.cash` (по id). */
    @Query("SELECT * FROM categories WHERE deleted = 0 AND kind = :kind ORDER BY id")
    fun categories(kind: CategoryKind): Flow<List<Category>>

    /** Все статьи обоих видов, в порядке `.cash`; дерево строится по `parentId`. */
    @Query("SELECT * FROM categories WHERE deleted = 0 ORDER BY id")
    fun allCategories(): Flow<List<Category>>

    /**
     * Для аналитики и главной: доходы и расходы по статьям за [from]..[to] в валюте счёта (`baseAmount` не берётся),
     * с операциями без статьи, и их число; переводы не считаются.
     */
    @Query(
        """
        SELECT o.categoryId AS categoryId, (o.expenseAccountId IS NOT NULL) AS expense, c.code AS currencyCode,
            SUM(COALESCE(o.expenseAmount, o.incomeAmount)) AS amount, COUNT(*) AS count
        FROM operations o
        JOIN accounts a ON a.id = COALESCE(o.expenseAccountId, o.incomeAccountId)
        JOIN currencies c ON c.id = a.currencyId
        WHERE (o.expenseAccountId IS NULL OR o.incomeAccountId IS NULL)
            AND o.date BETWEEN :from AND :to
        GROUP BY o.categoryId, expense, currencyCode
        """,
    )
    fun reportSums(from: Long, to: Long): Flow<List<ReportSum>>

    /**
     * Доходы и расходы по дням в валюте счёта, без пересчёта (`baseAmount` не берётся) и с операциями
     * без статьи — для плашки «+/− за день» на главной, столбиков аналитики и виджета; переводы не считаются.
     */
    @Query(
        """
        SELECT o.date AS date, (o.expenseAccountId IS NOT NULL) AS expense, c.code AS currencyCode,
            SUM(COALESCE(o.expenseAmount, o.incomeAmount)) AS amount
        FROM operations o
        JOIN accounts a ON a.id = COALESCE(o.expenseAccountId, o.incomeAccountId)
        JOIN currencies c ON c.id = a.currencyId
        WHERE (o.expenseAccountId IS NULL OR o.incomeAccountId IS NULL)
            AND o.date BETWEEN :from AND :to
        GROUP BY o.date, expense, currencyCode
        """,
    )
    fun dayTotals(from: Long, to: Long): Flow<List<DaySum>>

    /**
     * Последняя операция с суммами в валютах [a] и [b] (в любом порядке) — обмен между счетами
     * или расход/доход с `baseAmount`. Источник курса для окна ввода.
     */
    @Query(
        """
        SELECT fromCode, fromAmount, toCode, toAmount FROM (
            SELECT o.date, o.position, o.id, fc.code AS fromCode, o.expenseAmount AS fromAmount,
                tc.code AS toCode, o.incomeAmount AS toAmount
            FROM operations o
            JOIN accounts fa ON fa.id = o.expenseAccountId JOIN currencies fc ON fc.id = fa.currencyId
            JOIN accounts ta ON ta.id = o.incomeAccountId JOIN currencies tc ON tc.id = ta.currencyId
            WHERE fc.id != tc.id
            UNION ALL
            SELECT o.date, o.position, o.id, c.code, COALESCE(o.expenseAmount, o.incomeAmount), $BASE_CODE, o.baseAmount
            FROM operations o
            JOIN accounts a ON a.id = COALESCE(o.expenseAccountId, o.incomeAccountId)
            JOIN currencies c ON c.id = a.currencyId
            WHERE o.baseAmount IS NOT NULL
        )
        WHERE (fromCode = :a AND toCode = :b) OR (fromCode = :b AND toCode = :a)
        ORDER BY date DESC, position DESC, id DESC
        LIMIT 1
        """,
    )
    suspend fun lastExchange(a: String, b: String): Exchange?

    /**
     * Активный счёт последнего расхода ([expense]) или дохода (не перевода) — для ввода по тапу
     * на статью; null — таких операций ещё нет.
     */
    @Query(
        """
        SELECT a.id FROM operations o
        JOIN accounts a ON a.id = CASE WHEN :expense THEN o.expenseAccountId ELSE o.incomeAccountId END
        WHERE a.archived = 0 AND (o.expenseAccountId IS NULL OR o.incomeAccountId IS NULL)
        ORDER BY o.date DESC, o.position DESC, o.id DESC
        LIMIT 1
        """,
    )
    suspend fun lastAccount(expense: Boolean): Long?

    /** `position` новой операции дня [date]: max + 1 (как AbilityCash). */
    @Query("SELECT COALESCE(MAX(position), -1) + 1 FROM operations WHERE date = :date")
    suspend fun nextPosition(date: Long): Int

    @Insert suspend fun insertOperation(operation: Operation): Long

    /** Вставка в конец дня одной транзакцией — `position` без гонки двух сохранений. */
    @Transaction
    suspend fun insertAtEndOfDay(operation: Operation): Long =
        insertOperation(operation.copy(position = nextPosition(operation.date)))

    /** Расходы одного чека: записываются все или ни одного. */
    @Transaction
    suspend fun insertAllAtEndOfDay(operations: List<Operation>): List<Long> = operations.map { insertAtEndOfDay(it) }

    @Query("DELETE FROM operations WHERE id IN (:ids)") suspend fun deleteOperations(ids: List<Long>)
    @Update suspend fun updateOperation(operation: Operation)
    @Delete suspend fun deleteOperation(operation: Operation)
    @Query("SELECT * FROM operations WHERE id = :id") suspend fun operation(id: Long): Operation?

    /** Все операции, старые сверху — для экспорта CSV. */
    @Query("SELECT * FROM operations ORDER BY date, position, id") suspend fun allOperations(): List<Operation>

    /** То же, что [allOperations], но новые сверху и с подпиской — для поиска по всем месяцам. */
    @Query("SELECT * FROM operations ORDER BY date DESC, position DESC, id DESC")
    fun allOperationsFlow(): Flow<List<Operation>>

    /** До 5 последних разных непустых комментариев операций статьи [categoryId], новые первыми. */
    @Query(
        """
        SELECT comment FROM operations WHERE categoryId = :categoryId AND TRIM(comment) != ''
        GROUP BY comment ORDER BY MAX(date) DESC, MAX(id) DESC LIMIT 5
        """,
    )
    suspend fun recentComments(categoryId: Long): List<String>

    /** Правка [old] на [new]: id и `createdAt` прежние; тот же день — та же позиция, другой — в конец дня. */
    @Transaction
    suspend fun saveEdit(old: Operation, new: Operation) = updateOperation(
        new.copy(
            id = old.id,
            createdAt = old.createdAt,
            position = if (new.date == old.date) old.position else nextPosition(new.date),
        ),
    )

    /** Счета с валютой, включая архивные, — для правки операции (остаток не считается: 0). */
    @Query(
        """
        SELECT a.id AS accountId, a.name AS name, c.code AS currencyCode, c.precision AS precision, 0 AS balance
        FROM accounts a JOIN currencies c ON c.id = a.currencyId
        """,
    )
    fun accountsWithArchived(): Flow<List<AccountBalance>>

    /** Все счета, включая архивные, — для ленты операций. */
    @Query("SELECT * FROM accounts") fun allAccounts(): Flow<List<Account>>

    /** Операции за [from]..[to] (epochDay включительно), новые сверху. */
    @Query("SELECT * FROM operations WHERE date BETWEEN :from AND :to ORDER BY date DESC, position DESC, id DESC")
    fun operations(from: Long, to: Long): Flow<List<Operation>>

    /** Остаток = начальный + поступления − списания; считается, не хранится. */
    @Query(
        """
        SELECT a.id AS accountId, a.name AS name, c.code AS currencyCode, c.precision AS precision,
            a.startingBalance
            + COALESCE((SELECT SUM(o.incomeAmount) FROM operations o WHERE o.incomeAccountId = a.id), 0)
            - COALESCE((SELECT SUM(o.expenseAmount) FROM operations o WHERE o.expenseAccountId = a.id), 0)
            AS balance
        FROM accounts a JOIN currencies c ON c.id = a.currencyId
        WHERE a.archived = 0
        ORDER BY a.name
        """,
    )
    fun balances(): Flow<List<AccountBalance>>
}
