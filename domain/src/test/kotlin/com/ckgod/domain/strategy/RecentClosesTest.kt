package com.ckgod.domain.strategy

import com.ckgod.domain.model.DailyClose
import java.time.Instant
import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class RecentClosesTest {

    /** 2026-12 SOXL 실제 종가 */
    private val december = days(
        "12-10" to 30.56, "12-11" to 33.73, "12-14" to 30.71, "12-15" to 30.14, "12-16" to 35.96,
        "12-17" to 45.10, "12-18" to 45.27, "12-21" to 44.24, "12-22" to 38.15
    )
    private val orderTime = kst("2026-12-23T18:05")

    private fun days(vararg rows: Pair<String, Double>) = rows.map { (d, c) -> DailyClose(LocalDate.parse("2026-$d"), c) }
    private fun kst(local: String): Instant = Instant.parse("$local:00+09:00")
    private fun List<DailyClose>.without(day: String) = filter { it.date != LocalDate.parse("2026-$day") }
    private fun List<DailyClose>?.closes() = this?.map { it.close }

    private val expected = listOf(35.96, 45.10, 45.27, 44.24, 38.15)

    @Test
    fun `KIS 일별 종가가 있으면 가격 기록에 빈 날이 있어도 상관없다`() {
        assertEquals(expected, pickRecentCloses(december, december.without("12-21"), 38.15, orderTime).closes())
    }

    @Test
    fun `아직 끝나지 않은 당일 행은 쓰지 않는다`() {
        assertEquals(expected, pickRecentCloses(december + days("12-23" to 39.99), emptyList(), 38.15, orderTime).closes())
        // 정규장이 끝난 뒤(한국 12-24 06:30)에는 당일 종가가 들어간다
        val after = pickRecentCloses(december + days("12-23" to 39.99), emptyList(), 38.15, kst("2026-12-24T06:30"))
        assertEquals(listOf(45.10, 45.27, 44.24, 38.15, 39.99), after.closes())
    }

    @Test
    fun `KIS 를 못 받으면 가격 기록에 전일 종가를 붙인다`() {
        assertEquals(expected, pickRecentCloses(emptyList(), december.without("12-22"), 38.15, orderTime).closes())
    }

    @Test
    fun `가격 기록에 빠진 날이 있으면 null`() {
        // 2026-12-17 상황: 12-16 저녁 수집이 실패해 12-15 가 없고, 12-16 은 전일 종가로만 안다
        val recorded = december.filter { it.date <= LocalDate.parse("2026-12-14") }
        assertNull(pickRecentCloses(emptyList(), recorded, 35.96, kst("2026-12-17T18:05")))
        assertNull(pickRecentCloses(emptyList(), december.without("12-18"), 38.15, orderTime))
        assertNull(pickRecentCloses(emptyList(), emptyList(), 38.15, orderTime))
    }

    @Test
    fun `KIS 일별 종가에 전날이 아직 없으면 전일 종가를 붙인다`() {
        assertEquals(expected, pickRecentCloses(december.without("12-22"), emptyList(), 38.15, orderTime).closes())
        // 이틀이 비면 어느 날이 빠졌는지 알 수 없다
        assertNull(pickRecentCloses(december.without("12-22").without("12-21"), emptyList(), 38.15, orderTime))
    }

    @Test
    fun `휴장일 다음 주문은 휴장 전 종가를 두 번 세지 않는다`() {
        val christmas = december + days("12-23" to 39.0, "12-24" to 40.0)
        val monday = kst("2026-12-28T18:05")
        val beforeHoliday = listOf(45.27, 44.24, 38.15, 39.0, 40.0)
        assertEquals(beforeHoliday, pickRecentCloses(christmas, emptyList(), 40.0, monday).closes())
        // 배당락일이라 전일 종가가 배당만큼 낮게 온 경우
        assertEquals(beforeHoliday, pickRecentCloses(christmas, emptyList(), 39.91, monday).closes())
    }

    @Test
    fun `월요일 주문은 지난주 5일을 본다`() {
        val monday = kst("2026-12-21T18:05")
        val lastWeek = listOf(30.71, 30.14, 35.96, 45.10, 45.27)
        assertEquals(lastWeek, pickRecentCloses(december, emptyList(), 45.27, monday).closes())
        assertEquals(lastWeek, pickRecentCloses(emptyList(), december.filter { it.date <= LocalDate.parse("2026-12-18") }, 45.27, monday).closes())
    }
}
