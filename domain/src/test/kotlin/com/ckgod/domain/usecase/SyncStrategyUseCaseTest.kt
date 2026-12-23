package com.ckgod.domain.usecase

import com.ckgod.domain.backtest.BacktestInvestmentStatusRepository
import com.ckgod.domain.backtest.BacktestTradeHistoryRepository
import com.ckgod.domain.model.*
import com.ckgod.domain.repository.AccountRepository
import com.ckgod.domain.repository.ExecutionRepository
import kotlinx.coroutines.runBlocking
import java.time.Clock
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SyncStrategyUseCaseTest {

    private val soxl = InvestmentStatus(
        ticker = "SOXL", totalInvested = 10748.83, initialCapital = 11700.0, tValue = 27.57, cash = 951.17,
        division = 30, avgPrice = 85.9906, quantity = 125, targetRate = 20.0, realizedTotalProfit = 1061.59,
        updatedAt = "", starMode = StarMode.P1_2
    )

    private class FailingAccount : AccountRepository {
        override suspend fun getAccountBalance(): AccountStatus = throw IllegalStateException("잔고 조회 실패 [EGW00201]")
        override suspend fun getPresentAccountBalance(): PresentAccountStatus = throw UnsupportedOperationException()
        override suspend fun getTotalAsset(): TotalAsset = throw UnsupportedOperationException()
    }

    private class Executions(private val list: List<ExecutionInfo>) : ExecutionRepository {
        val requested = mutableListOf<Pair<String, String>>()
        override suspend fun getExecutionList(startDate: String, endDate: String): List<ExecutionInfo> {
            requested += startDate to endDate
            return list
        }
    }

    private class Holding(private val holding: HoldingStock) : AccountRepository {
        override suspend fun getAccountBalance() = AccountStatus(listOf(holding))
        override suspend fun getPresentAccountBalance(): PresentAccountStatus = throw UnsupportedOperationException()
        override suspend fun getTotalAsset(): TotalAsset = throw UnsupportedOperationException()
    }

    @Test
    fun `새벽 정산은 전날(KST) 주문의 체결과 손익만 반영한다`() = runBlocking {
        val clock = Clock.fixed(ZonedDateTime.of(2026, 11, 17, 6, 20, 0, 0, ZoneId.of("Asia/Seoul")).toInstant(), ZoneId.of("Asia/Seoul"))
        val histories = BacktestTradeHistoryRepository()
        histories.save(sell("Y", 80.0).copy(orderTime = LocalDateTime.of(2026, 11, 16, 18, 5), realizedProfitAmount = 100.0))
        histories.save(sell("OLD", 80.0).copy(orderTime = LocalDateTime.of(2026, 11, 15, 18, 5), realizedProfitAmount = 50.0))
        val statuses = BacktestInvestmentStatusRepository().apply { initialize(soxl) }
        val executions = Executions(emptyList())
        val account = Holding(HoldingStock("SOXL", "SOXL", 125.0, 85.9906, 0.0, 0.0, 10748.83))

        SyncStrategyUseCase(account, statuses, executions, histories, clock)()

        assertEquals(listOf("20261116" to "20261116"), executions.requested)
        val after = statuses.get("SOXL")!!
        assertEquals(soxl.realizedTotalProfit + 100.0, after.realizedTotalProfit)
        assertEquals("2026-11-17T06:20", after.updatedAt)
    }

    @Test
    fun `지난 정산이 빠졌으면 밀린 주문일까지 반영하고 다시 돌려도 두 번 더하지 않는다`() = runBlocking {
        val clock = Clock.fixed(ZonedDateTime.of(2026, 11, 18, 6, 20, 0, 0, ZoneId.of("Asia/Seoul")).toInstant(), ZoneId.of("Asia/Seoul"))
        val histories = BacktestTradeHistoryRepository()
        histories.save(sell("A", 80.0).copy(orderTime = LocalDateTime.of(2026, 11, 16, 18, 5), role = OrderRole.QUARTER_SELL))
        histories.save(sell("B", 80.0).copy(orderTime = LocalDateTime.of(2026, 11, 17, 18, 5), role = OrderRole.QUARTER_SELL))
        val statuses = BacktestInvestmentStatusRepository().apply { initialize(soxl.copy(lastSettledDate = "2026-11-15")) }
        val executions = Executions(listOf(filled("A", price = 100.0, qty = 10.0), filled("B", price = 90.0, qty = 10.0)))
        val account = Holding(HoldingStock("SOXL", "SOXL", 105.0, 85.9906, 0.0, 0.0, 9029.0))
        val useCase = SyncStrategyUseCase(account, statuses, executions, histories, clock)

        useCase()

        assertEquals("20261116" to "20261117", executions.requested.single())
        val after = statuses.get("SOXL")!!
        assertEquals(27.57 * 0.75 * 0.75, after.tValue, 1e-9)
        assertEquals(951.17 + 1000.0 + 900.0, after.cash, 1e-9)
        assertEquals(soxl.realizedTotalProfit + 200.0 + 100.0, after.realizedTotalProfit, 1e-9)
        assertEquals("2026-11-17", after.lastSettledDate)

        useCase()
        assertEquals(after, statuses.get("SOXL"))
    }

    @Test
    fun `체결 결과를 못 받은 주문이 있으면 정산하지 않고 다음으로 미룬다`() = runBlocking {
        val clock = Clock.fixed(ZonedDateTime.of(2026, 11, 17, 6, 20, 0, 0, ZoneId.of("Asia/Seoul")).toInstant(), ZoneId.of("Asia/Seoul"))
        val histories = BacktestTradeHistoryRepository()
        histories.save(sell("A", 80.0).copy(orderTime = LocalDateTime.of(2026, 11, 16, 18, 5), role = OrderRole.QUARTER_SELL))
        val before = soxl.copy(lastSettledDate = "2026-11-15")
        val statuses = BacktestInvestmentStatusRepository().apply { initialize(before) }
        val account = Holding(HoldingStock("SOXL", "SOXL", 115.0, 85.9906, 0.0, 0.0, 9889.0))

        SyncStrategyUseCase(account, statuses, Executions(emptyList()), histories, clock)()

        assertEquals(before, statuses.get("SOXL"))
    }

    @Test
    fun `잔고 조회가 실패하면 투자 상태를 덮어쓰지 않는다`() = runBlocking {
        val statuses = BacktestInvestmentStatusRepository().apply { initialize(soxl) }
        val useCase = SyncStrategyUseCase(FailingAccount(), statuses, Executions(emptyList()), BacktestTradeHistoryRepository())

        val results = useCase()

        assertTrue(results.isEmpty())
        assertEquals(soxl, statuses.get("SOXL"))
    }

    @Test
    fun `평단을 모르는 매도 체결은 실현 손익으로 잡지 않는다`() = runBlocking {
        val histories = BacktestTradeHistoryRepository()
        histories.save(sell(orderNo = "0001", avgPrice = 0.0))
        histories.save(sell(orderNo = "0002", avgPrice = 80.0))
        val executions = Executions(listOf(filled("0001", price = 100.0, qty = 10.0), filled("0002", price = 100.0, qty = 10.0)))
        val useCase = SyncStrategyUseCase(FailingAccount(), BacktestInvestmentStatusRepository(), executions, histories)

        useCase()

        assertEquals(0.0, histories.findByOrderNo("0001")!!.realizedProfitAmount)
        assertEquals(200.0, histories.findByOrderNo("0002")!!.realizedProfitAmount)
    }

    private fun sell(orderNo: String, avgPrice: Double) = TradeHistory(
        ticker = "SOXL", orderNo = orderNo, orderSide = OrderSide.SELL, orderType = OrderType.LIMIT,
        orderPrice = 100.0, orderQuantity = 10, orderTime = LocalDateTime.now(), tValue = 27.0, avgPrice = avgPrice
    )

    private fun filled(orderNo: String, price: Double, qty: Double) =
        ExecutionInfo(ticker = "SOXL", orderNo = orderNo, filledPrice = price, filledQuantity = qty, orderQuantity = qty)
}
