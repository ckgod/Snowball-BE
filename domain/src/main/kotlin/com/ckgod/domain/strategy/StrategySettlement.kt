package com.ckgod.domain.strategy

import com.ckgod.domain.model.InvestmentStatus
import com.ckgod.domain.model.OrderRole
import com.ckgod.domain.model.OrderSide
import com.ckgod.domain.model.OrderStatus
import com.ckgod.domain.model.StrategyMode
import com.ckgod.domain.model.TradeHistory

/**
 * 하루치 전략 주문의 체결 결과로 T·잔금을 갱신한다 (무한매수법 V4.0). 실정산과 백테스트가 같은 계산을 쓴다.
 *
 * 일반모드 T
 * - 1회 매수 +1, 절반 매수 +0.5 (전반전은 별%·평단 두 주문이 각각 절반)
 * - 쿼터매도(별지점 LOC 1/4) ×0.75
 * - 지정가 매도 뒤 LOC 매수: ×0.25 + 1 (또는 + 0.5)
 * - 사다리 1주 매수는 그날 매수 총액을 1회분에 맞추는 보조라 따로 세지 않는다
 *   (사다리는 본 매수보다 아래라, 사다리가 체결된 날은 본 매수도 이미 체결됐다)
 *
 * 리버스모드 T
 * - 매도 체결 T × (1 - 2 / 분할) (20분할 0.9, 30분할 0.9333.., 40분할 0.95)
 * - 매수 체결 T + (분할 - T) × 0.25
 *
 * 보유가 0 이 되면 사이클 종료: T = 0, 잔금 = min(원금, 남은 돈) (단리), 일반모드.
 */
object StrategySettlement {

    /**
     * @param status 계좌 잔고까지 반영한 상태 ([InvestmentStatus.updateFromAccount] 뒤)
     * @param dayOrders 그날 낸 전략 주문 기록 (체결 동기화 뒤). 역할(role) 없는 수동 주문은 무시한다
     * @param orderDate 주문일. 같은 날을 두 번 반영하지 않는 데 쓴다
     */
    fun settle(status: InvestmentStatus, dayOrders: List<TradeHistory>, orderDate: String): InvestmentStatus {
        if (status.lastSettledDate == orderDate) return status

        val orders = dayOrders.filter { it.role != null }
        val filled = orders.filter { it.isFilled() }

        val cashDelta = filled.sumOf { order ->
            val amount = order.filledQuantity * order.filledPrice
            if (order.orderSide == OrderSide.BUY) -amount else amount
        }

        val soldOut = status.quantity == 0 && filled.any { it.orderSide == OrderSide.SELL }
        if (soldOut) {
            // 단리: 수익은 떼어 두고 원금으로 다시 시작한다. 손실로 끝났으면 외부 자금 없이 남은 돈으로 시작한다
            return status.copy(
                tValue = 0.0,
                cash = minOf(status.initialCapital, status.cash + cashDelta),
                mode = StrategyMode.NORMAL,
                reverseDays = 0,
                lastSettledDate = orderDate
            )
        }

        val isReverseDay = orders.any { it.role!!.isReverse }
        val newT = if (isReverseDay) reverseT(status, filled) else normalT(status.tValue, orders, filled)

        // 첫날 MOC 가 거부·취소돼 하나도 안 팔렸으면 다음 주문이 다시 첫날이다
        val mocOrders = orders.filter { it.role == OrderRole.REVERSE_MOC }
        val mocMissed = mocOrders.isNotEmpty() && mocOrders.none { it.isFilled() }

        return status.copy(
            tValue = newT,
            cash = status.cash + cashDelta,
            reverseDays = if (mocMissed) 0 else status.reverseDays,
            lastSettledDate = orderDate
        )
    }

    private fun normalT(t: Double, orders: List<TradeHistory>, filled: List<TradeHistory>): Double {
        var next = t

        if (filled.any { it.role == OrderRole.QUARTER_SELL }) {
            next *= 0.75
        }
        filled.firstOrNull { it.role == OrderRole.TARGET_SELL }?.let { target ->
            // 보유의 3/4 가 다 팔리면 ×0.25. 연장 시간에 일부만 팔리면 판 비율만큼 줄인다
            val soldRatio = target.filledQuantity.toDouble() / target.orderQuantity
            next *= 1.0 - 0.75 * soldRatio
        }

        // 본 매수가 두 개(전반전 별%·평단)면 하나당 절반, 하나면 1회
        val mainBuys = orders.filter { it.role!!.isMainBuy }
        if (mainBuys.isNotEmpty()) {
            val filledMain = filled.count { it.role!!.isMainBuy }
            next += filledMain.toDouble() / mainBuys.size
        }
        return next
    }

    private fun reverseT(status: InvestmentStatus, filled: List<TradeHistory>): Double {
        val division = status.division
        var next = status.tValue
        if (filled.any { it.role == OrderRole.REVERSE_MOC || it.role == OrderRole.REVERSE_SELL }) {
            next *= 1.0 - 2.0 / division
        }
        if (filled.any { it.role == OrderRole.REVERSE_BUY }) {
            next += (division - next) * 0.25
        }
        return next
    }

    private fun TradeHistory.isFilled(): Boolean =
        (status == OrderStatus.FILLED || status == OrderStatus.PARTIAL) && filledQuantity > 0
}
