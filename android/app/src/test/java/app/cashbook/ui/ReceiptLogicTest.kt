package app.cashbook.ui

import app.cashbook.data.Money
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class ReceiptLogicTest {
    private fun m(s: String) = Money.parse(s)
    private val lines = listOf(
        ReceiptLine(1, m("200"), "Овощи"), ReceiptLine(2, m("100")), ReceiptLine(3, m("300"), "Чипсы"), ReceiptLine(4, m("400")),
    )

    @Test fun readyOnlyWhenLinesMatchTotalExactly() {
        assertTrue(receiptReady(m("1000"), lines))
        assertFalse(receiptReady(m("1000,01"), lines)) // не хватает копейки
        assertFalse(receiptReady(m("999,99"), lines)) // лишняя копейка
        assertFalse(receiptReady(m("1000"), emptyList()))
        assertFalse(receiptReady(null, lines))
        assertFalse(receiptReady(0, emptyList()))
        // Нулевая строка суммы не меняет, но расхода из неё не сделать.
        assertFalse(receiptReady(m("1000"), lines + ReceiptLine(5, 0)))
    }

    @Test fun leftSkipsLineBeingEdited() {
        assertEquals(m("200"), receiptLeft(m("1200"), lines))
        assertEquals(m("-50"), receiptLeft(m("950"), lines))
        assertEquals(m("400"), receiptLeft(m("1000"), lines, except = 3))
    }

    @Test fun commonCommentGoesFirst() {
        assertEquals("АТБ, Чипсы", receiptComment(" АТБ ", "Чипсы"))
        assertEquals("АТБ", receiptComment("АТБ", " "))
        assertEquals("Чипсы", receiptComment("", "Чипсы"))
        assertEquals("", receiptComment("", ""))
    }

    @Test fun hintsDropCommonComment() {
        assertEquals(listOf("Чипсы", "Хлеб"), receiptHints(listOf("АТБ, Чипсы", "АТБ", "Чипсы", "Хлеб"), "АТБ", ""))
        assertEquals(listOf("АТБ, Чипсы"), receiptHints(listOf("АТБ, Чипсы"), "", ""))
    }

    @Test fun buildsOneExpensePerLine() {
        val ops = receiptOperations(7, m("1000"), lines, "АТБ", 20000) { it / 2 }
        assertEquals(listOf("АТБ, Овощи", "АТБ", "АТБ, Чипсы", "АТБ"), ops.map { it.comment })
        assertEquals(listOf(1L, 2L, 3L, 4L), ops.map { it.categoryId })
        assertEquals(m("1000"), ops.sumOf { it.expenseAmount!! })
        assertEquals(m("100"), ops[0].baseAmount)
        assertTrue(ops.all { it.expenseAccountId == 7L && it.incomeAccountId == null && it.date == 20000L })
        assertThrows(IllegalArgumentException::class.java) { receiptOperations(7, m("999"), lines, "", 20000) { null } }
    }

    @Test fun amountsFollowAccountPrecision() {
        // Счёт сменили на валюту без копеек: 12,50 + 12,50 = 25 станет 13 + 13 и уже не сойдётся молча.
        val rounded = receiptLines(listOf(ReceiptLine(1, m("12,50")), ReceiptLine(2, m("12,50"))), 0)
        assertEquals(listOf(m("13"), m("13")), rounded.map { it.amount })
        assertFalse(receiptReady(m("25"), rounded))
    }
}
