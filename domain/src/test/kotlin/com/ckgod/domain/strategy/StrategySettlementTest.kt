package com.ckgod.domain.strategy

import com.ckgod.domain.model.*
import java.time.LocalDateTime
import kotlin.test.Test
import kotlin.test.assertEquals

class StrategySettlementTest {

    private val base = InvestmentStatus(
        ticker = "SOXL", totalInvested = 0.0, initialCapital = 11700.0, division = 30, avgPrice = 60.0,
        quantity = 100, targetRate = 20.0, realizedTotalProfit = 0.0, updatedAt = "", starMode = StarMode.P1_2,
        tValue = 10.0, cash = 5000.0
    )

    private fun order(role: OrderRole, side: OrderSide, qty: Int, filledQty: Int = 0, price: Double = 50.0) = TradeHistory(
        ticker = "SOXL", orderNo = role.name + qty, orderSide = side, orderType = OrderType.LOC, orderPrice = price,
        orderQuantity = qty, orderTime = LocalDateTime.of(2026, 12, 11, 18, 5), tValue = 0.0, role = role,
        status = if (filledQty > 0) OrderStatus.FILLED else OrderStatus.CANCELED,
        filledQuantity = filledQty, filledPrice = if (filledQty > 0) price else 0.0
    )

    private fun settle(status: InvestmentStatus, vararg orders: TradeHistory) =
        StrategySettlement.settle(status, orders.toList(), "2026-12-11")

    @Test
    fun `전반전 별% 와 평단이 모두 체결되면 +1, 별% 만이면 +0_5`() {
        val star = order(OrderRole.STAR_BUY, OrderSide.BUY, 3, 3)
        val avgFilled = order(OrderRole.AVG_BUY, OrderSide.BUY, 4, 4)
        val avgMissed = order(OrderRole.AVG_BUY, OrderSide.BUY, 4, 0)
        val ladder = order(OrderRole.LADDER_BUY, OrderSide.BUY, 1, 1, price = 40.0)

        assertEquals(11.0, settle(base, star, avgFilled, ladder).tValue, 1e-9)
        assertEquals(10.5, settle(base, star, avgMissed).tValue, 1e-9)
    }

    @Test
    fun `후반전 본 매수가 체결되면 사다리 체결과 상관없이 +1`() {
        val result = settle(
            base.copy(tValue = 20.0),
            order(OrderRole.STAR_BUY, OrderSide.BUY, 8, 8, 35.0),
            order(OrderRole.LADDER_BUY, OrderSide.BUY, 1, 1, 33.0),
            order(OrderRole.LADDER_BUY, OrderSide.BUY, 1, 1, 30.0)
        )
        assertEquals(21.0, result.tValue, 1e-9)
        assertEquals(5000.0 - 8 * 35.0 - 33.0 - 30.0, result.cash, 1e-9)
    }

    @Test
    fun `쿼터매도는 ×0_75, 지정가 매도 뒤 LOC 매수는 ×0_25 + 1`() {
        assertEquals(7.5, settle(base, order(OrderRole.QUARTER_SELL, OrderSide.SELL, 25, 25)).tValue, 1e-9)
        val afterLimit = settle(
            base,
            order(OrderRole.TARGET_SELL, OrderSide.SELL, 75, 75, 72.0),
            order(OrderRole.STAR_BUY, OrderSide.BUY, 5, 5)
        )
        assertEquals(10.0 * 0.25 + 1.0, afterLimit.tValue, 1e-9)
    }

    @Test
    fun `리버스 매도는 T × (1 - 2÷분할), 매수는 T + (분할 - T) × 0_25`() {
        val reverse = base.copy(tValue = 29.5, mode = StrategyMode.REVERSE)
        assertEquals(29.5 * (1 - 2.0 / 30), settle(reverse, order(OrderRole.REVERSE_MOC, OrderSide.SELL, 9, 9)).tValue, 1e-9)
        assertEquals(29.5 + 0.5 * 0.25, settle(reverse, order(OrderRole.REVERSE_BUY, OrderSide.BUY, 10, 10)).tValue, 1e-9)
    }

    @Test
    fun `리버스 첫날 MOC 가 안 팔렸으면 다음 주문도 첫날이다`() {
        val first = base.copy(tValue = 29.5, mode = StrategyMode.REVERSE, reverseDays = 1)
        val missed = settle(first, order(OrderRole.REVERSE_MOC, OrderSide.SELL, 6))
        assertEquals(0, missed.reverseDays)
        assertEquals(29.5, missed.tValue)
        assertEquals(1, settle(first, order(OrderRole.REVERSE_MOC, OrderSide.SELL, 6, 6)).reverseDays)

        // 둘째 날부터는 별지점에 못 팔아도 정상이다
        val second = first.copy(reverseDays = 2)
        assertEquals(2, settle(second, order(OrderRole.REVERSE_SELL, OrderSide.SELL, 6)).reverseDays)
    }

    @Test
    fun `다 팔리면 사이클을 끝내고 원금으로 다시 시작한다 - 손실로 끝나면 남은 돈으로`() {
        val ended = base.copy(quantity = 0, mode = StrategyMode.REVERSE, reverseDays = 3)
        val profit = settle(ended, order(OrderRole.TARGET_SELL, OrderSide.SELL, 100, 100, 72.0))  // 5000 + 7200
        assertEquals(0.0, profit.tValue)
        assertEquals(11700.0, profit.cash)
        assertEquals(StrategyMode.NORMAL, profit.mode)

        val loss = settle(ended, order(OrderRole.REVERSE_SELL, OrderSide.SELL, 75, 75, 40.0))  // 5000 + 3000
        assertEquals(8000.0, loss.cash, 1e-9)
    }

    @Test
    fun `같은 주문일을 두 번 정산하지 않고 수동 주문은 세지 않는다`() {
        val manual = order(OrderRole.STAR_BUY, OrderSide.BUY, 5, 5).copy(role = null, isManual = true)
        val once = settle(base, order(OrderRole.STAR_BUY, OrderSide.BUY, 5, 5), manual)
        assertEquals(11.0, once.tValue, 1e-9)
        assertEquals(5000.0 - 250.0, once.cash, 1e-9)
        assertEquals(once, settle(once, order(OrderRole.STAR_BUY, OrderSide.BUY, 5, 5)))
    }
}
