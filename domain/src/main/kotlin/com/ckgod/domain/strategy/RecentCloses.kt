package com.ckgod.domain.strategy

import com.ckgod.domain.model.DailyClose
import com.ckgod.domain.repository.StockPriceHistoryRepository
import com.ckgod.domain.repository.StockRepository
import kotlinx.datetime.toJavaLocalDate
import org.slf4j.LoggerFactory
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import kotlin.math.abs

private val logger = LoggerFactory.getLogger("com.ckgod.domain.strategy.RecentCloses")

/** 리버스 별지점이 보는 거래일 수 */
const val STAR_POINT_DAYS = 5

private val NEW_YORK: ZoneId = ZoneId.of("America/New_York")
private val REGULAR_CLOSE: LocalTime = LocalTime.of(16, 0)

/**
 * 리버스 별지점용 최근 5거래일 종가 (오래된 순). 실주문과 화면 표시가 같은 값을 쓴다.
 * KIS 일별 시세를 먼저 쓰고, 못 받으면 가격 기록(DB)으로 대신한다.
 *
 * @param basePrice 직전 정규장 종가. 0 이면(시세 조회 실패) 쓰지 않는다
 * @return 5거래일이 빠짐없이 모이지 않으면 null. 하루가 빠진 평균으로 주문하지 않게 한다
 */
suspend fun recentCloses(
    ticker: String,
    basePrice: Double,
    stockRepository: StockRepository,
    priceHistoryRepository: StockPriceHistoryRepository,
    now: Instant
): List<Double>? {
    val daily = runCatching { stockRepository.getDailyCloses(ticker) }
        .onFailure { logger.error("[$ticker] KIS 일별 종가 조회 실패 - 가격 기록으로 대신함", it) }
        .getOrDefault(emptyList())
    val recorded = runCatching { priceHistoryRepository.getRecentPrices(ticker, 10) }
        .onFailure { logger.error("[$ticker] 가격 기록 조회 실패", it) }
        .getOrDefault(emptyList())
        .map { DailyClose(it.date.toJavaLocalDate(), it.close) }

    val picked = pickRecentCloses(daily, recorded, basePrice, now)
    if (picked == null) {
        logger.error("[$ticker] 최근 ${STAR_POINT_DAYS}거래일 종가에 빠진 날이 있음 - KIS 마지막 ${daily.maxOfOrNull { it.date }}, 기록 마지막 ${recorded.maxOfOrNull { it.date }}")
    }
    return picked?.map { it.close }
}

internal fun pickRecentCloses(
    daily: List<DailyClose>,
    recorded: List<DailyClose>,
    basePrice: Double,
    now: Instant
): List<DailyClose>? {
    val lastWeekday = lastClosedWeekday(now)
    fun List<DailyClose>.closed() = filter { it.close > 0.0 && it.date <= lastWeekday }.sortedBy { it.date }

    val fromKis = daily.closed()
    val useKis = fromKis.size >= STAR_POINT_DAYS
    val rows = if (useKis) fromKis else recorded.closed()
    val last = rows.lastOrNull() ?: return null

    val complete = if (last.date == lastWeekday) {
        rows
    } else {
        // 마지막 평일 종가가 없다. 휴장일이었거나 아직 안 들어온 것이다. 휴장일이면 전일 종가가 마지막 행과 같다
        if (hasWeekdayBetween(last.date, lastWeekday)) return null
        // KIS 전일 종가는 배당락일에 배당만큼 낮아져서 온다 (2026-09-22 SOXL 141.93 → 141.84)
        val sameTolerance = if (useKis) last.close * 0.005 else 0.011
        val missing = recorded.find { it.date == lastWeekday }?.close
            ?: basePrice.takeIf { it > 0.0 && abs(it - last.close) > sameTolerance }
        if (missing != null) rows + DailyClose(lastWeekday, missing) else rows
    }

    val picked = complete.takeLast(STAR_POINT_DAYS)
    if (picked.size < STAR_POINT_DAYS) return null
    // 가격 기록은 수집이 실패한 날이 비어 있을 수 있다. 휴장일과 구별할 수 없으므로 평일이 비면 쓰지 않는다
    if (!useKis && picked.zipWithNext().any { (a, b) -> hasWeekdayBetween(a.date, b.date) }) return null
    return picked
}

/** 정규장이 끝난 마지막 평일 (뉴욕 기준). 휴장일은 모르므로 휴장한 평일일 수도 있다 */
private fun lastClosedWeekday(now: Instant): LocalDate {
    val newYork = now.atZone(NEW_YORK)
    var date = newYork.toLocalDate()
    if (newYork.toLocalTime() < REGULAR_CLOSE) date = date.minusDays(1)
    while (date.isWeekend()) date = date.minusDays(1)
    return date
}

private fun hasWeekdayBetween(from: LocalDate, to: LocalDate): Boolean =
    generateSequence(from.plusDays(1)) { it.plusDays(1) }.takeWhile { it < to }.any { !it.isWeekend() }

private fun LocalDate.isWeekend() = dayOfWeek == DayOfWeek.SATURDAY || dayOfWeek == DayOfWeek.SUNDAY
