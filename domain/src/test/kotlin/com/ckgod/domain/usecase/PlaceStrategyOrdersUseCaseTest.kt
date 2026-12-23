package com.ckgod.domain.usecase

import com.ckgod.domain.backtest.BacktestInvestmentStatusRepository
import com.ckgod.domain.backtest.BacktestTradeHistoryRepository
import com.ckgod.domain.model.*
import com.ckgod.domain.repository.AccountRepository
import com.ckgod.domain.repository.ExecutionRepository
import com.ckgod.domain.repository.StockPriceHistoryRepository
import com.ckgod.domain.repository.StockRepository
import kotlinx.coroutines.runBlocking
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class PlaceStrategyOrdersUseCaseTest {

    /** 2026-10-14 SOXL 상황: 평단 146.08, 전일 종가 127.57, 프리장 호가 약 125.96 */
    private class FakeStockRepository(
        private val previousClose: Double,
        private val live: Double,
        private val daily: List<DailyClose> = emptyList()
    ) : StockRepository {
        val sent = mutableListOf<OrderRequest>()
        override suspend fun getCurrentPrice(stockCode: String, includeDayMarket: Boolean) = MarketPrice(
            ticker = stockCode, price = live.toString(), previousClose = previousClose.toString(), changeRate = "0",
            open = "0", high = "0", low = "0", volume = "0", krwPrice = "0", krwChangeAmount = "0", exchangeRate = "1450"
        )
        override suspend fun getDailyCloses(stockCode: String) = daily
        override suspend fun getExchangeRate() = 1450.0
        override suspend fun postOrder(buyOrders: List<OrderRequest>, sellOrders: List<OrderRequest>): OrderSubmission {
            val all = buyOrders + sellOrders
            sent += all
            return OrderSubmission(all.mapIndexed { i, o -> OrderResponse(o, "%04d".format(i + 1), "180500") }, emptyList())
        }
    }

    private val account = object : AccountRepository {
        override suspend fun getAccountBalance(): AccountStatus = throw UnsupportedOperationException()
        override suspend fun getBalance(ticker: String) = HoldingStock(ticker, ticker, 16.0, 146.08, 126.0, -13.0, 2337.0)
        override suspend fun getPresentAccountBalance(): PresentAccountStatus = throw UnsupportedOperationException()
        override suspend fun getTotalAsset(): TotalAsset = throw UnsupportedOperationException()
    }

    private val soxl = InvestmentStatus(
        ticker = "SOXL", totalInvested = 2337.0, initialCapital = 20000.0, avgPrice = 146.08, quantity = 16,
        targetRate = 20.0, realizedTotalProfit = 0.0, updatedAt = "", tValue = 4.674, cash = 500.0 * (40 - 4.674)
    )

    private fun statusRepo(status: InvestmentStatus = soxl) = BacktestInvestmentStatusRepository().apply { initialize(status) }

    private object NoExecutions : ExecutionRepository {
        override suspend fun getExecutionList(startDate: String, endDate: String) = emptyList<ExecutionInfo>()
    }

    private object NoRecords : StockPriceHistoryRepository {
        override suspend fun getPriceByDate(ticker: String, date: kotlinx.datetime.LocalDate) = null
        override suspend fun getPriceRange(ticker: String, startDate: kotlinx.datetime.LocalDate, endDate: kotlinx.datetime.LocalDate) = emptyList<StockPriceHistory>()
        override suspend fun getLatestPrice(ticker: String) = null
        override suspend fun getAllPricesByDate(date: kotlinx.datetime.LocalDate) = emptyList<StockPriceHistory>()
        override suspend fun getRecentPrices(ticker: String, days: Int) = emptyList<StockPriceHistory>()
    }

    /** 2026-12-23(수) 18:05 KST */
    private val clock = Clock.fixed(Instant.parse("2026-12-23T09:05:00Z"), ZoneId.of("Asia/Seoul"))

    /** SOXL 실제 종가. 마지막은 장이 열리기 전의 당일 행이라 평균에 들어가면 안 된다 */
    private val soxlDaily = listOf(
        "2026-12-15" to 30.14, "2026-12-16" to 35.96, "2026-12-17" to 45.10, "2026-12-18" to 45.27,
        "2026-12-21" to 44.24, "2026-12-22" to 38.15, "2026-12-23" to 39.99
    ).map { (date, close) -> DailyClose(LocalDate.parse(date), close) }

    private val reverseSoxl = InvestmentStatus(
        ticker = "SOXL", totalInvested = 8458.07, initialCapital = 11700.0, division = 30, avgPrice = 59.9863, quantity = 141,
        targetRate = 20.0, realizedTotalProfit = 0.0, updatedAt = "", starMode = StarMode.P1_2, tValue = 28.178, cash = 433.45,
        mode = StrategyMode.REVERSE, reverseDays = 2
    )

    private fun useCase(stock: StockRepository, statuses: BacktestInvestmentStatusRepository, histories: BacktestTradeHistoryRepository = BacktestTradeHistoryRepository(), rejecting: OrderRejectionChecker = checker(), executions: ExecutionRepository = NoExecutions) =
        PlaceStrategyOrdersUseCase(
            stock, account, statuses, histories, rejecting, NoRecords,
            SyncStrategyUseCase(account, statuses, executions, histories, clock), clock
        )

    @Test
    fun `LOC 매수가는 전일 종가의 115% (큰수) 를 넘지 않는다`() = runBlocking {
        val stock = FakeStockRepository(previousClose = 127.57, live = 125.96)
        useCase(stock, statusRepo())("SOXL")

        val cap = 146.70  // floor(127.57 * 1.15, 2)
        val locBuys = stock.sent.filter { it.side == OrderSide.BUY && it.type == OrderType.LOC }
        assertTrue(locBuys.all { it.price <= cap }, "상한 초과: ${locBuys.map { it.price }}")
        assertTrue(locBuys.any { it.price == cap }, "별% 매수가 큰수로 잘려야 한다: ${locBuys.map { it.price }}")
        assertTrue(locBuys.any { it.price == 146.08 }, "상한 아래인 평단 LOC 는 그대로: ${locBuys.map { it.price }}")
        assertTrue(stock.sent.all { it.role != null })
    }

    @Test
    fun `T 가 분할-1 을 넘으면 리버스 첫날 MOC 를 내고 상태를 저장한다`() = runBlocking {
        val stock = FakeStockRepository(previousClose = 120.0, live = 120.0)
        val statuses = statusRepo(soxl.copy(tValue = 39.2, cash = 300.0))
        useCase(stock, statuses)("SOXL")

        // 보유 16주 × 2/40 = 0주라 MOC 도 없다. 첫날은 매수도 하지 않는다
        assertEquals(emptyList(), stock.sent)
        val saved = statuses.get("SOXL")!!
        assertEquals(StrategyMode.REVERSE, saved.mode)
        assertEquals(1, saved.reverseDays)
    }

    @Test
    fun `리버스 둘째 날부터 최근 5거래일 종가 평균을 별지점으로 잡는다`() = runBlocking {
        val stock = FakeStockRepository(previousClose = 38.15, live = 39.0, daily = soxlDaily)
        val statuses = statusRepo(reverseSoxl)
        useCase(stock, statuses)("SOXL")

        // (35.96 + 45.10 + 45.27 + 44.24 + 38.15) / 5 = 41.744
        val mainBuy = stock.sent.first { it.role == OrderRole.REVERSE_BUY }
        assertEquals(41.73, mainBuy.price)
        assertEquals(2, mainBuy.quantity)  // 433.45 / 4 / 41.73
        assertEquals(listOf(36.12, 27.09, 21.67, 18.06), stock.sent.filter { it.role == OrderRole.LADDER_BUY }.map { it.price })
        assertEquals(3, statuses.get("SOXL")!!.reverseDays)
    }

    @Test
    fun `최근 종가가 모자라면 주문을 내지 않고 사유를 거래 내역에 남긴다`() = runBlocking {
        val stock = FakeStockRepository(previousClose = 38.15, live = 39.0, daily = emptyList())
        val statuses = statusRepo(reverseSoxl)
        val histories = BacktestTradeHistoryRepository()
        useCase(stock, statuses, histories)("SOXL")

        assertEquals(emptyList(), stock.sent)
        assertEquals(reverseSoxl, statuses.get("SOXL"))
        val skipped = histories.findByTicker("SOXL").single()
        assertEquals(OrderStatus.REJECTED, skipped.status)
        assertEquals(0, skipped.orderQuantity)
        assertEquals(null, skipped.role)
    }

    /** 12-22 에 산 3주가 아직 장부에 없는 상태 */
    private val unsettled = reverseSoxl.copy(tValue = 27.5706667, cash = 547.90, lastSettledDate = "2026-12-21")
    private suspend fun boughtYesterday() = BacktestTradeHistoryRepository().apply {
        save(
            TradeHistory(
                ticker = "SOXL", orderNo = "B1", orderSide = OrderSide.BUY, orderType = OrderType.LOC, orderPrice = 40.13,
                orderQuantity = 3, orderTime = LocalDateTime.of(2026, 12, 22, 18, 5), tValue = 27.57, role = OrderRole.REVERSE_BUY
            )
        )
    }

    @Test
    fun `새벽 정산이 빠졌으면 주문 전에 반영하고 그 값으로 주문한다`() = runBlocking {
        val stock = FakeStockRepository(previousClose = 38.15, live = 39.0, daily = soxlDaily)
        val statuses = statusRepo(unsettled)
        val executions = object : ExecutionRepository {
            override suspend fun getExecutionList(startDate: String, endDate: String) =
                listOf(ExecutionInfo("SOXL", "B1", filledPrice = 38.15, filledQuantity = 3.0, orderQuantity = 3.0))
        }
        useCase(stock, statuses, boughtYesterday(), executions = executions)("SOXL")

        val after = statuses.get("SOXL")!!
        assertEquals(28.178, after.tValue, 1e-4)
        assertEquals(433.45, after.cash, 1e-9)
        assertEquals("2026-12-22", after.lastSettledDate)
        assertEquals(2, stock.sent.first { it.role == OrderRole.REVERSE_BUY }.quantity)  // 433.45 / 4 / 41.73. 반영 전 잔금이면 3주
    }

    @Test
    fun `지난 체결을 끝내 반영하지 못하면 주문을 내지 않는다`() = runBlocking {
        val stock = FakeStockRepository(previousClose = 38.15, live = 39.0, daily = soxlDaily)
        val statuses = statusRepo(unsettled)
        val histories = boughtYesterday()
        useCase(stock, statuses, histories)("SOXL")  // 체결 내역이 비어서 온다

        assertEquals(emptyList(), stock.sent)
        assertEquals(unsettled, statuses.get("SOXL"))
        assertEquals(OrderStatus.REJECTED, histories.findByTicker("SOXL").single { it.role == null }.status)
    }

    @Test
    fun `접수 뒤 거래소가 거부한 주문은 REJECTED 와 사유로 고친다`() = runBlocking {
        val stock = FakeStockRepository(previousClose = 127.57, live = 125.96)
        val histories = BacktestTradeHistoryRepository()
        val rejecting = checker(mapOf("0001" to "[6008] Limit Price Too Aggressive"))

        useCase(stock, statusRepo(), histories, rejecting)("SOXL")

        val rejected = histories.findByOrderNo("0001")!!
        assertEquals(OrderStatus.REJECTED, rejected.status)
        assertTrue(rejected.failReason!!.contains("Too Aggressive"))
        assertEquals(OrderStatus.PENDING, histories.findByOrderNo("0002")?.status)
    }
}
