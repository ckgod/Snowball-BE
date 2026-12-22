package com.ckgod.presentation.mapper

import com.ckgod.domain.model.InvestmentStatus
import com.ckgod.domain.model.MarketPrice
import com.ckgod.domain.model.OrderRequest
import com.ckgod.domain.model.OrderSubmission
import com.ckgod.domain.model.StockPriceHistory
import com.ckgod.domain.model.StrategyMode
import com.ckgod.domain.repository.StockPriceHistoryRepository
import com.ckgod.domain.repository.StockRepository
import com.ckgod.snowball.model.TradePhase
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals

class InvestmentStatusMapperTest {

    private val status = InvestmentStatus(
        ticker = "SOXL", totalInvested = 10748.83, initialCapital = 11700.0, tValue = 27.57, cash = 951.17, division = 30,
        avgPrice = 85.9906, quantity = 125, targetRate = 20.0, realizedTotalProfit = 1061.59, updatedAt = ""
    )

    private class Prices(private val price: MarketPrice?) : StockRepository {
        var includeDayMarket: Boolean? = null
        override suspend fun getCurrentPrice(stockCode: String, includeDayMarket: Boolean): MarketPrice? {
            this.includeDayMarket = includeDayMarket
            return price
        }
        override suspend fun getExchangeRate() = 1450.0
        override suspend fun postOrder(buyOrders: List<OrderRequest>, sellOrders: List<OrderRequest>): OrderSubmission =
            throw UnsupportedOperationException()
    }

    private class Closes(private val closes: List<Double>) : StockPriceHistoryRepository {
        override suspend fun getPriceByDate(ticker: String, date: LocalDate) = null
        override suspend fun getPriceRange(ticker: String, startDate: LocalDate, endDate: LocalDate) = emptyList<StockPriceHistory>()
        override suspend fun getLatestPrice(ticker: String) = null
        override suspend fun getAllPricesByDate(date: LocalDate) = emptyList<StockPriceHistory>()
        override suspend fun getRecentPrices(ticker: String, days: Int) = closes.mapIndexed { i, close ->
            val now = LocalDateTime(2026, 12, 21, 0, 0)
            StockPriceHistory(0, ticker, LocalDate(2026, 12, 1 + i), close, close, close, close, close, 0, now, now)
        }
    }

    private fun quote(price: String, previousClose: String) = Prices(
        MarketPrice(
            ticker = "SOXL", price = price, previousClose = previousClose, changeRate = "0", open = "0", high = "0",
            low = "0", volume = "0", krwPrice = "0", krwChangeAmount = "0", exchangeRate = "1335.8", isDayMarket = false
        )
    )

    // 2026-12-22 실제 상태: 리버스 첫날 MOC 9주를 판 다음 날
    private val reverse = status.copy(
        tValue = 27.5707, cash = 547.90, avgPrice = 60.461, quantity = 138, mode = StrategyMode.REVERSE, reverseDays = 1
    )

    @Test
    fun `리버스모드는 최근 5일 종가 평균으로 다음 매수·매도 가격을 보여 준다`() = runBlocking {
        // 가격 기록은 12-18 까지, 12-21 종가 44.24 는 KIS 전일 종가로 붙는다
        val closes = Closes(listOf(30.71, 30.14, 35.96, 45.10, 45.27))

        val response = InvestmentStatusMapper.toResponse(reverse, quote("42.6", "44.24"), closes)

        assertEquals(TradePhase.EXHAUSTED, response.phase)
        assertEquals(40.14, response.nextSellStarPrice)  // (30.14 + 35.96 + 45.10 + 45.27 + 44.24) / 5
        assertEquals(40.13, response.nextBuyStarPrice)
        assertEquals(0.0, response.nextSellTargetPrice)
        assertEquals(547.90 / 4, response.oneTimeAmount)
    }

    @Test
    fun `T 가 분할-1 을 넘었으면 주문 전에도 리버스 첫날(MOC 매도, 매수 없음)로 보여 준다`() = runBlocking {
        val exhausted = reverse.copy(tValue = 29.54, mode = StrategyMode.NORMAL, reverseDays = 0)

        val response = InvestmentStatusMapper.toResponse(exhausted, quote("45", "45.27"), Closes(listOf(45.27)))

        assertEquals(TradePhase.EXHAUSTED, response.phase)
        assertEquals(0.0, response.nextSellStarPrice)
        assertEquals(0.0, response.nextBuyStarPrice)
    }

    @Test
    fun `직전 종가가 평단 -20% 를 넘으면 일반모드 가격으로 돌아온다`() = runBlocking {
        val response = InvestmentStatusMapper.toResponse(reverse, quote("49", "48.38"), Closes(listOf(48.38)))

        assertEquals(TradePhase.BACK_HALF, response.phase)
        assertEquals(reverse.targetSellPrice, response.nextSellTargetPrice)
        assertEquals(reverse.starSellPrice, response.nextSellStarPrice)
    }

    @Test
    fun `현재가를 주간거래 우선으로 조회해 응답을 만든다`() = runBlocking {
        val repo = Prices(
            MarketPrice(
                ticker = "SOXL", price = "53.79", previousClose = "58.32", changeRate = "-7.77", open = "0", high = "0",
                low = "0", volume = "0", krwPrice = "0", krwChangeAmount = "0", exchangeRate = "1335.8", isDayMarket = true
            )
        )

        val response = InvestmentStatusMapper.toResponse(status, repo, Closes(emptyList()))

        assertEquals(true, repo.includeDayMarket)
        assertEquals(InvestmentStatusMapper.toResponse(status, 53.79, -7.77, 1335.8, isDayMarket = true), response)
    }

    @Test
    fun `시세가 없으면 현재가 0 으로 만든다`() = runBlocking {
        val response = InvestmentStatusMapper.toResponse(status, Prices(null), Closes(emptyList()))

        assertEquals(InvestmentStatusMapper.toResponse(status, 0.0, 0.0, null, isDayMarket = false), response)
    }
}
