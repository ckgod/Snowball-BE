package com.ckgod.domain.strategy

import com.ckgod.domain.model.InvestmentStatus
import com.ckgod.domain.model.OrderRequest
import com.ckgod.domain.model.OrderRole
import com.ckgod.domain.model.OrderSide
import com.ckgod.domain.model.OrderType
import com.ckgod.domain.model.TradePhase
import java.math.BigDecimal
import java.math.RoundingMode

/**
 * 무한매수법(V4.0) 하루치 주문 계산. 저장소·API 를 부르지 않고 상태와 가격만으로 주문 목록을 만든다.
 * 실주문(PlaceStrategyOrdersUseCase)과 백테스트가 같은 계산을 쓴다.
 *
 * 일반모드
 * - 첫 매수(보유 0): 직전 종가 +15% (큰수) 에 1회분 LOC
 * - 전반전: 1회분 절반은 별지점-0.01 LOC, 나머지는 평단 LOC
 * - 후반전: 1회분 전액 별지점-0.01 LOC
 * - 매도: 보유 1/4 별지점 LOC, 나머지 목표가 지정가
 *
 * 리버스모드
 * - 첫날: 보유의 2/분할 (30분할 1/15) MOC 매도, 매수 없음
 * - 둘째 날부터 별지점 = 직전 5거래일 종가 평균. 2/분할 을 별지점 LOC 매도, 잔금/4 를 별지점-0.01 LOC 매수
 *
 * 공통
 * - 매수가가 직전 종가 +15% 를 넘으면 그 값으로 낮춘다 (큰수매수. 거래소가 현재가와 너무 먼 주문을 거부한다)
 * - 본 매수 아래로 1주씩 사다리 4칸: k 번째 칸 = 매수 시도액 / (본 매수 수량 + k).
 *   종가가 어느 칸까지 내려와도 그날 산 총액이 시도액과 거의 같아진다
 */
object OrderPlanner {

    const val LADDER_STEPS = 4

    /**
     * @param notes 계산 중 기본 규칙에서 벗어난 조정(큰수 적용 등). 실주문은 로그로 남긴다
     */
    data class Plan(
        val buyOrders: List<OrderRequest>,
        val sellOrders: List<OrderRequest>,
        val notes: List<String>
    )

    /**
     * @param status 모드를 정한 상태 ([InvestmentStatus.resolveModeForOrder] 뒤)
     * @param basePrice 직전 정규장 종가
     * @param currentQuantity 계좌의 실제 보유 수량
     * @param recentCloses 직전 거래일까지의 종가 (오래된 순). 리버스모드 별지점(최근 5개 평균)에 쓴다
     */
    fun plan(
        status: InvestmentStatus,
        basePrice: Double,
        currentQuantity: Int,
        recentCloses: List<Double> = emptyList()
    ): Plan {
        val notes = mutableListOf<String>()
        val bigPrice = floor2(basePrice * (1.0 + InvestmentStatus.BIG_BUY_RATE))

        return if (status.phase == TradePhase.REVERSE) {
            planReverse(status, basePrice, bigPrice, currentQuantity, recentCloses, notes)
        } else {
            planNormal(status, bigPrice, currentQuantity, notes)
        }
    }

    private fun planNormal(
        status: InvestmentStatus,
        bigPrice: Double,
        currentQuantity: Int,
        notes: MutableList<String>
    ): Plan {
        val amount = status.oneTimeAmount
        val sells = mutableListOf<OrderRequest>()
        val mains = mutableListOf<OrderRequest>()

        if (currentQuantity == 0 || status.avgPrice == 0.0) {
            addBuy(mains, status, bigPrice, (amount / bigPrice).toInt(), OrderRole.FIRST_BUY)
            return Plan(mains + ladder(status, amount, mains), sells, notes)
        }

        val quarterQty = currentQuantity / 4
        val restQty = currentQuantity - quarterQty
        if (quarterQty > 0) {
            sells += order(status, OrderSide.SELL, OrderType.LOC, status.starSellPrice, quarterQty, OrderRole.QUARTER_SELL)
        }
        if (restQty > 0) {
            sells += order(status, OrderSide.SELL, OrderType.LIMIT, status.targetSellPrice, restQty, OrderRole.TARGET_SELL)
        }

        val starPrice = capToBig(status.starBuyPrice, bigPrice, notes, "별지점")
        when (status.phase) {
            TradePhase.FRONT_HALF -> {
                val starQty = ((amount / 2.0) / starPrice).toInt()
                addBuy(mains, status, starPrice, starQty, OrderRole.STAR_BUY)
                // 별%가 0 에 가까우면 평단이 매도점과 겹칠 수 있어 매수점(별지점-0.01) 아래로 둔다
                val avgPrice = capToBig(minOf(floor2(status.avgPrice), status.starBuyPrice), bigPrice, notes, "평단")
                val avgQty = ((amount - starQty * starPrice) / avgPrice).toInt()
                addBuy(mains, status, avgPrice, avgQty, OrderRole.AVG_BUY)
            }
            else -> {
                addBuy(mains, status, starPrice, (amount / starPrice).toInt(), OrderRole.STAR_BUY)
            }
        }
        return Plan(mains + ladder(status, amount, mains), sells, notes)
    }

    private fun planReverse(
        status: InvestmentStatus,
        basePrice: Double,
        bigPrice: Double,
        currentQuantity: Int,
        recentCloses: List<Double>,
        notes: MutableList<String>
    ): Plan {
        val sellQty = currentQuantity * 2 / status.division
        if (status.reverseDays == 0) {
            notes += "리버스모드 첫날 - MOC 매도 ${sellQty}주, 매수 없음"
            val sells = if (sellQty > 0) {
                listOf(order(status, OrderSide.SELL, OrderType.MOC, 0.0, sellQty, OrderRole.REVERSE_MOC))
            } else emptyList()
            return Plan(emptyList(), sells, notes)
        }

        val closes = recentCloses.takeLast(5)
        val starPoint = if (closes.isNotEmpty()) {
            BigDecimal.valueOf(closes.average()).setScale(2, RoundingMode.HALF_UP).toDouble()
        } else {
            notes += "최근 종가 기록 없음 - 직전 종가로 별지점 대신함"
            basePrice
        }
        notes += "리버스 별지점(최근 ${closes.size}일 종가 평균): $starPoint"

        val sells = if (sellQty > 0) {
            listOf(order(status, OrderSide.SELL, OrderType.LOC, starPoint, sellQty, OrderRole.REVERSE_SELL))
        } else emptyList()

        val amount = status.reverseBuyAmount
        val buyPrice = capToBig(floor2(starPoint - 0.01), bigPrice, notes, "리버스 별지점")
        val mains = mutableListOf<OrderRequest>()
        addBuy(mains, status, buyPrice, (amount / buyPrice).toInt(), OrderRole.REVERSE_BUY)
        return Plan(mains + ladder(status, amount, mains), sells, notes)
    }

    /**
     * 본 매수 아래 1주씩 [LADDER_STEPS] 칸. 칸 가격 = 시도액 / (본 매수 수량 + k), 센트 아래 버림.
     * 본 매수가 둘(전반전)이면 낮은 쪽보다 아래인 칸만 쓴다.
     */
    private fun ladder(status: InvestmentStatus, amount: Double, mains: List<OrderRequest>): List<OrderRequest> {
        if (amount <= 0.0) return emptyList()
        val baseQty = mains.sumOf { it.quantity }
        val lowestMain = mains.minOfOrNull { it.price } ?: Double.MAX_VALUE
        val steps = mutableListOf<OrderRequest>()
        var k = 1
        while (steps.size < LADDER_STEPS && k <= LADDER_STEPS + 20) {
            val price = floor2(amount / (baseQty + k))
            if (price > 0.0 && price < lowestMain) {
                steps += order(status, OrderSide.BUY, OrderType.LOC, price, 1, OrderRole.LADDER_BUY)
            }
            k++
        }
        return steps
    }

    private fun addBuy(target: MutableList<OrderRequest>, status: InvestmentStatus, price: Double, qty: Int, role: OrderRole) {
        if (qty > 0 && price > 0.0) {
            target += order(status, OrderSide.BUY, OrderType.LOC, price, qty, role)
        }
    }

    private fun capToBig(price: Double, bigPrice: Double, notes: MutableList<String>, label: String): Double {
        if (price <= bigPrice) return price
        notes += "$label 매수가 큰수 적용: ${"%.2f".format(price)} -> ${"%.2f".format(bigPrice)}"
        return bigPrice
    }

    private fun order(
        status: InvestmentStatus,
        side: OrderSide,
        type: OrderType,
        price: Double,
        qty: Int,
        role: OrderRole
    ) = OrderRequest(
        ticker = status.ticker,
        exchange = status.exchange,
        side = side,
        type = type,
        price = price,
        quantity = qty,
        role = role
    )

    /** 센트 아래 버림. Double 곱셈·나눗셈 오차로 한 틱 내려가지 않게 십진수로 자른다 */
    private fun floor2(value: Double): Double =
        BigDecimal.valueOf(value).setScale(2, RoundingMode.FLOOR).toDouble()
}
