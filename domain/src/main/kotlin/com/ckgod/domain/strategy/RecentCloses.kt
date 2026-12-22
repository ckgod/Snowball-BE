package com.ckgod.domain.strategy

import com.ckgod.domain.repository.StockPriceHistoryRepository
import org.slf4j.LoggerFactory
import kotlin.math.abs

private val logger = LoggerFactory.getLogger("com.ckgod.domain.strategy.RecentCloses")

/**
 * 리버스 별지점용 최근 종가 (오래된 순, 마지막이 직전 거래일). 실주문과 화면 표시가 같은 값을 쓴다.
 * 가격 기록은 새벽에 모으므로 직전 거래일 종가가 아직 없을 수 있다. 그러면 KIS 전일 종가를 붙인다.
 *
 * @param basePrice 직전 정규장 종가. 0 이면(시세 조회 실패) 기록만 쓴다
 */
suspend fun StockPriceHistoryRepository.recentCloses(ticker: String, basePrice: Double): List<Double> {
    val closes = runCatching { getRecentPrices(ticker, 10) }
        .onFailure { logger.error("[$ticker] 최근 가격 조회 실패", it) }
        .getOrDefault(emptyList())
        .sortedBy { it.date }
        .map { it.close }
    if (basePrice <= 0.0) return closes
    return if (closes.isEmpty() || abs(closes.last() - basePrice) > 0.011) closes + basePrice else closes
}
