package com.ckgod.domain.model

import com.ckgod.domain.utils.roundTo2Decimal
import java.time.LocalDate
import java.time.LocalDateTime

/**
 * 종목 하나의 무한매수법(V4.0) 진행 상태.
 *
 * T 와 잔금은 계좌에서 계산하지 않고 체결이 날 때마다 규칙대로 갱신해 저장한다 ([StrategySettlement]).
 * 1회 매수금은 저장하지 않고 매일 `잔금 / (분할 - T)` 로 계산한다.
 */
data class InvestmentStatus(
    val ticker: String,              // 종목명 (예: TQQQ)
    val fullName: String? = null,    // 종목 풀네임
    val totalInvested: Double,       // 보유분 매수 원가 (계좌 기준, 표시용)
    val initialCapital: Double,      // 원금. 사이클이 끝나면 잔금을 이 값으로 다시 시작한다 (단리)
    val division: Int = 40,          // 분할 수
    val avgPrice: Double,            // 내 평단가
    val quantity: Int = 0,           // 보유 수량
    val targetRate: Double,          // 기준 % (목표 수익률)
    val realizedTotalProfit: Double, // 총 실현 손익
    val updatedAt: String,           // 마지막 갱신 시간
    val starMode: StarMode = StarMode.P2_3,
    val tValue: Double = 0.0,        // 진행 회차 T. 소수점 제한 없음
    val cash: Double = 0.0,          // 이 종목 몫의 잔금 (달러)
    val mode: StrategyMode = StrategyMode.NORMAL,
    val reverseDays: Int = 0,        // 리버스모드에서 주문을 낸 날 수. 0 이면 다음 주문이 리버스 첫날(MOC 매도)
    val lastSettledDate: String? = null // T·잔금에 반영한 마지막 주문일 (같은 날 두 번 정산 방지)
) {

    /** [date] 까지의 주문이 T·잔금에 반영됐는지. 정산한 적 없는 새 종목은 반영할 것이 없다 */
    fun isSettledThrough(date: LocalDate): Boolean = lastSettledDate == null || LocalDate.parse(lastSettledDate) >= date

    /** 일반모드 1회 매수금 = 잔금 / (분할 - T) */
    val oneTimeAmount: Double
        get() {
            val remaining = division - tValue
            return if (remaining > 0.0) cash / remaining else 0.0
        }

    /** 리버스모드 하루 매수 시도액 = 잔금 / 4 */
    val reverseBuyAmount: Double
        get() = cash / 4.0

    /**
     * 별%. P1_2 는 targetRate × (1 - 2T / division) 로 T = division / 2 에서 0%,
     * P2_3 은 targetRate × (1 - 1.5T / division) 로 T = division × 2/3 에서 0%.
     */
    val starPercent: Double
        get() = when (starMode) {
            StarMode.P1_2 -> targetRate * (1.0 - (2.0 * tValue / division))
            StarMode.P2_3 -> targetRate * (1.0 - (1.5 * tValue / division))
        }

    val phase: TradePhase
        get() {
            if (mode == StrategyMode.REVERSE) return TradePhase.REVERSE
            val half = when (starMode) {
                StarMode.P1_2 -> division / 2.0
                StarMode.P2_3 -> division * 2.0 / 3.0
            }
            return if (tValue < half) TradePhase.FRONT_HALF else TradePhase.BACK_HALF
        }

    val exchange: Exchange get() = Exchange.of(ticker)

    /** 별지점 = 평단 × (1 + 별%). 매도점은 별지점 그대로 */
    val starSellPrice: Double
        get() = (avgPrice * (1.0 + starPercent / 100.0)).roundTo2Decimal()

    val targetSellPrice: Double
        get() = (avgPrice * (1.0 + targetRate / 100.0)).roundTo2Decimal()

    /** 매수점 = 별지점 - 0.01 (매도점과 겹치지 않게) */
    val starBuyPrice: Double
        get() = (starSellPrice - 0.01).roundTo2Decimal()

    /** 화면에 보여 줄 다음 매수 기준가. 보유가 없으면 첫 매수(종가 + 큰수 비율) */
    fun getBuyPrice(currentPrice: Double): Double {
        return if (avgPrice == 0.0) {
            (currentPrice * (1.0 + BIG_BUY_RATE)).roundTo2Decimal()
        } else {
            starBuyPrice
        }
    }

    /**
     * 저녁 주문 직전에 모드를 정한다.
     *
     * - 리버스 → 일반: 직전 종가가 평단 × (1 - 기준%) 를 넘으면 (SOXL -20%, TQQQ -15%)
     * - 일반 → 리버스: T 가 분할 - 1 을 넘으면 (1회분 미만 남음 = 소진)
     *
     * 일반모드로 돌아오면 1회 매수금은 자동으로 `잔금 / (분할 - T)` 가 된다.
     */
    fun resolveModeForOrder(basePrice: Double): InvestmentStatus {
        var resolved = this
        if (resolved.mode == StrategyMode.REVERSE &&
            (resolved.quantity == 0 || basePrice > resolved.avgPrice * (1.0 - targetRate / 100.0))
        ) {
            resolved = resolved.copy(mode = StrategyMode.NORMAL, reverseDays = 0)
        }
        if (resolved.mode == StrategyMode.NORMAL && resolved.quantity > 0 && resolved.tValue > division - 1) {
            resolved = resolved.copy(mode = StrategyMode.REVERSE, reverseDays = 0)
        }
        return resolved
    }

    /** 계좌 잔고로 보유 정보와 실현 손익을 갱신한다. T·잔금은 [StrategySettlement] 가 따로 갱신한다 */
    fun updateFromAccount(
        name: String?,
        totalInvested: Double,
        avgPrice: Double,
        quantity: Int,
        dailyProfit: Double,
        updatedAt: LocalDateTime
    ): InvestmentStatus {
        return copy(
            fullName = name ?: fullName,
            totalInvested = totalInvested,
            avgPrice = avgPrice,
            quantity = quantity,
            realizedTotalProfit = realizedTotalProfit + dailyProfit,
            updatedAt = updatedAt.toString()
        )
    }

    companion object {
        /** 큰수매수·첫 매수 상한: 직전 종가보다 15% 위 */
        const val BIG_BUY_RATE = 0.15
    }
}

enum class StrategyMode {
    NORMAL,  // 일반모드
    REVERSE  // 소진 후 리버스모드
}

enum class TradePhase(val description: String) {
    FRONT_HALF("전반전"),
    BACK_HALF("후반전"),
    REVERSE("리버스모드")
}

enum class StarMode {
    P1_2,
    P2_3
}
