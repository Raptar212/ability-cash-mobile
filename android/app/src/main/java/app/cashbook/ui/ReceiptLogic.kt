package app.cashbook.ui

import app.cashbook.data.Operation

/** Строка чека: статья или подстатья [categoryId], сумма в валюте счёта и свой комментарий. */
data class ReceiptLine(val categoryId: Long, val amount: Long, val comment: String = "")

/** Сколько от [total] ещё не разнесено по [lines]; меньше нуля — лишнее. Строка [except] (её правят) не считается. */
fun receiptLeft(total: Long, lines: List<ReceiptLine>, except: Int? = null): Long =
    total - lines.filterIndexed { i, _ -> i != except }.sumOf { it.amount }

/** Чек можно записать: суммы годятся и строки сошлись с [total] точно. */
fun receiptReady(total: Long?, lines: List<ReceiptLine>): Boolean =
    amountError(total) == null && lines.isNotEmpty() && lines.all { amountError(it.amount) == null } && receiptLeft(total!!, lines) == 0L

/** Суммы строк с точностью валюты счёта: после смены счёта на валюту без копеек лишние знаки округляются. */
fun receiptLines(lines: List<ReceiptLine>, precision: Int): List<ReceiptLine> =
    lines.map { it.copy(amount = Calc.eval(toExpr(it.amount), precision) ?: it.amount) }

/** Комментарий операции: сначала общий для чека, потом свой — «АТБ, Чипсы»; любой может быть пустым. */
fun receiptComment(common: String, own: String): String =
    listOf(common.trim(), own.trim()).filter { it.isNotEmpty() }.joinToString(", ")

/** Подсказки к строке: из прошлых комментариев убран общий [common], иначе вышло бы «АТБ, АТБ, Чипсы». */
fun receiptHints(recent: List<String>, common: String, typed: String): List<String> {
    val shop = common.trim()
    return commentHints(
        if (shop.isEmpty()) recent else recent.map { it.removePrefix("$shop, ") }.filter { it != shop }.distinct(),
        typed,
    )
}

/** Расходы чека со счёта [accountId]; [base] — пересчёт суммы в базовую валюту, null — без пересчёта. */
fun receiptOperations(
    accountId: Long,
    total: Long,
    lines: List<ReceiptLine>,
    common: String,
    date: Long,
    base: (Long) -> Long?,
): List<Operation> {
    require(receiptReady(total, lines)) { "Строки чека не сходятся с общей суммой" }
    return lines.map {
        Operation(
            date = date, expenseAccountId = accountId, expenseAmount = it.amount,
            categoryId = it.categoryId, comment = receiptComment(common, it.comment), baseAmount = base(it.amount),
        )
    }
}
