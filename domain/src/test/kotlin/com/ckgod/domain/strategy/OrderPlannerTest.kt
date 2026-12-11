package com.ckgod.domain.strategy

import com.ckgod.domain.model.*
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** 기대값은 infinite_buying_v4.md 의 매수·매도 예시 숫자다 */
class OrderPlannerTest {

    private fun status(
        tValue: Double, oneTime: Double, avgPrice: Double, quantity: Int,
        division: Int = 40, mode: StrategyMode = StrategyMode.NORMAL, reverseDays: Int = 0, cash: Double? = null
    ) = InvestmentStatus(
        ticker = "SOXL", totalInvested = avgPrice * quantity, initialCapital = 20000.0, division = division,
        avgPrice = avgPrice, quantity = quantity, targetRate = 20.0, realizedTotalProfit = 0.0, updatedAt = "",
        starMode = StarMode.P1_2, tValue = tValue, cash = cash ?: (oneTime * (division - tValue)),
        mode = mode, reverseDays = reverseDays
    )

    private fun List<OrderRequest>.priceQty() = map { it.price to it.quantity }

    @Test
    fun `후반전은 1회분 전액을 별지점-0_01 에 사고 사다리 4칸을 붙인다 (문서 예시)`() {
        // 40분할 T=20 이면 별% 0 → 별지점 = 평단 59.55, 1회 568.50
        val plan = OrderPlanner.plan(status(20.0, 568.50, 59.55, 140), basePrice = 55.0, currentQuantity = 140)

        assertEquals(
            listOf(59.54 to 9, 56.85 to 1, 51.68 to 1, 47.37 to 1, 43.73 to 1),
            plan.buyOrders.priceQty()
        )
        assertEquals(listOf(OrderRole.STAR_BUY) + List(4) { OrderRole.LADDER_BUY }, plan.buyOrders.map { it.role })
        assertEquals(listOf(59.55 to 35, 71.46 to 105), plan.sellOrders.priceQty())
        assertEquals(listOf(OrderType.LOC, OrderType.LIMIT), plan.sellOrders.map { it.type })
    }

    @Test
    fun `전반전은 절반은 별지점, 나머지는 평단에 산다 (문서 예시)`() {
        // 40분할 T=8 → 별% 12, 평단 69.75 → 별지점 78.12, 1회 539.23
        val plan = OrderPlanner.plan(status(8.0, 539.23, 69.75, 100), basePrice = 70.0, currentQuantity = 100)

        assertEquals(
            listOf(78.11 to 3, 69.75 to 4, 67.40 to 1, 59.91 to 1, 53.92 to 1, 49.02 to 1),
            plan.buyOrders.priceQty()
        )
        assertEquals(listOf(OrderRole.STAR_BUY, OrderRole.AVG_BUY), plan.buyOrders.take(2).map { it.role })
    }

    @Test
    fun `첫 매수는 직전 종가 +15% 에 1회분을 건다`() {
        val plan = OrderPlanner.plan(status(0.0, 617.89, 0.0, 0), basePrice = 45.93, currentQuantity = 0)

        assertEquals(emptyList(), plan.sellOrders)
        assertEquals(listOf(52.81 to 11, 51.49 to 1, 47.53 to 1, 44.13 to 1, 41.19 to 1), plan.buyOrders.priceQty())
        assertEquals(OrderRole.FIRST_BUY, plan.buyOrders.first().role)
    }

    @Test
    fun `별지점이 직전 종가 +15% 보다 높으면 큰수로 낮춘다`() {
        // 2026-12-11 SOXL: 30분할 T 25.54, 평단 68.68, 종가 30.01
        val plan = OrderPlanner.plan(status(25.54, 301.25, 68.68, 112, division = 30), basePrice = 30.01, currentQuantity = 112)

        val main = plan.buyOrders.first()
        assertEquals(34.51, main.price)
        assertEquals(8, main.quantity)
        assertTrue(plan.notes.any { it.contains("큰수") })
        assertEquals(4, plan.buyOrders.count { it.role == OrderRole.LADDER_BUY })
    }

    @Test
    fun `리버스 첫날은 보유의 2÷분할 을 MOC 로 팔고 사지 않는다`() {
        val s = status(29.5, 0.0, 68.68, 149, division = 30, mode = StrategyMode.REVERSE, cash = 300.0)
        val plan = OrderPlanner.plan(s, basePrice = 30.0, currentQuantity = 149)

        assertEquals(emptyList(), plan.buyOrders)
        assertEquals(listOf(OrderType.MOC to 9), plan.sellOrders.map { it.type to it.quantity })  // 149 / 15 = 9
        assertEquals(OrderRole.REVERSE_MOC, plan.sellOrders.single().role)
    }

    @Test
    fun `리버스 둘째 날부터 5일 평균 별지점에 팔고 잔금의 4분의 1 을 산다 (문서 예시)`() {
        val s = status(37.5, 0.0, 70.0, 200, mode = StrategyMode.REVERSE, reverseDays = 1, cash = 544.47 * 4)
        val plan = OrderPlanner.plan(
            s, basePrice = 47.0, currentQuantity = 200,
            recentCloses = listOf(99.0, 48.0, 49.0, 48.5, 48.62, 48.98)  // 최근 5개 평균 48.62
        )

        assertEquals(listOf(48.62 to 10), plan.sellOrders.priceQty())  // 200 / 20
        assertEquals(
            listOf(48.61 to 11, 45.37 to 1, 41.88 to 1, 38.89 to 1, 36.29 to 1),
            plan.buyOrders.priceQty()
        )
        assertEquals(OrderRole.REVERSE_BUY, plan.buyOrders.first().role)
    }

    @Test
    fun `T 가 분할-1 을 넘으면 리버스, 종가가 평단 -20% 를 넘으면 일반모드로 돌아온다`() {
        val normal = status(29.39, 0.0, 68.68, 149, division = 30, cash = 215.0)
        val reverse = normal.resolveModeForOrder(basePrice = 37.0)
        assertEquals(StrategyMode.REVERSE, reverse.mode)
        assertEquals(0, reverse.reverseDays)

        val stay = reverse.copy(tValue = 27.0, reverseDays = 3).resolveModeForOrder(basePrice = 54.0)  // 68.68*0.8 = 54.94
        assertEquals(StrategyMode.REVERSE, stay.mode)
        val back = reverse.copy(tValue = 27.0, reverseDays = 3).resolveModeForOrder(basePrice = 55.0)
        assertEquals(StrategyMode.NORMAL, back.mode)
        assertEquals(215.0 / 3.0, back.oneTimeAmount, 1e-9)  // 잔금 / (30 - 27)
    }
}
