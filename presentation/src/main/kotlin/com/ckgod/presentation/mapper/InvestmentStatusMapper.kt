package com.ckgod.presentation.mapper

import com.ckgod.domain.model.InvestmentStatus
import com.ckgod.domain.model.StrategyMode
import com.ckgod.domain.repository.StockPriceHistoryRepository
import com.ckgod.domain.repository.StockRepository
import com.ckgod.domain.strategy.OrderPlanner
import com.ckgod.domain.strategy.recentCloses
import com.ckgod.domain.model.TradePhase as DomainPhase
import com.ckgod.snowball.model.TradePhase as PresentationPhase
import com.ckgod.domain.utils.roundTo2Decimal
import com.ckgod.snowball.model.InvestmentStatusResponse
import java.time.Instant

object InvestmentStatusMapper {
    /**
     * 현재가를 조회해 응답을 만든다. 화면용이라 주간거래 세션 중엔 주간 시세를 먼저 쓴다.
     * 모드는 다음 주문 때 정해질 모드로 보여 준다. T 가 분할 - 1 을 넘은 날은 주문 전이라도 리버스모드로 나간다.
     */
    suspend fun toResponse(
        status: InvestmentStatus,
        stockRepository: StockRepository,
        priceHistoryRepository: StockPriceHistoryRepository,
        now: Instant = Instant.now()
    ): InvestmentStatusResponse {
        val marketPrice = stockRepository.getCurrentPrice(status.ticker, includeDayMarket = true)
        val basePrice = marketPrice?.previousClose?.toDoubleOrNull() ?: 0.0
        val resolved = status.resolveModeForOrder(basePrice)
        val reversePlan = if (resolved.mode == StrategyMode.REVERSE) {
            val closes = recentCloses(status.ticker, basePrice, stockRepository, priceHistoryRepository, now).orEmpty()
            OrderPlanner.plan(resolved, basePrice.takeIf { it > 0.0 } ?: closes.lastOrNull() ?: 0.0, resolved.quantity, closes)
        } else null
        return toResponse(
            status = resolved,
            reversePlan = reversePlan,
            currentPrice = marketPrice?.price?.toDoubleOrNull() ?: 0.0,
            dailyChangeRate = marketPrice?.changeRate?.toDoubleOrNull() ?: 0.0,
            exchangeRate = marketPrice?.exchangeRate?.toDoubleOrNull(),
            isDayMarket = marketPrice?.isDayMarket ?: false
        )
    }

    fun toResponse(
        status: InvestmentStatus,
        currentPrice: Double,
        dailyChangeRate: Double,
        exchangeRate: Double?,
        isDayMarket: Boolean = false,
        reversePlan: OrderPlanner.Plan? = null
    ): InvestmentStatusResponse {
        val rawProfitRate = if (status.avgPrice > 0) {
            ((currentPrice - status.avgPrice) / status.avgPrice) * 100.0
        } else {
            0.0
        }

        val profitRate = rawProfitRate.roundTo2Decimal()
        val starPercent = status.starPercent.roundTo2Decimal()
        val profitAmount = (status.quantity * (currentPrice - status.avgPrice)).roundTo2Decimal()

        val tradePhase = when(status.phase) {
            DomainPhase.FRONT_HALF -> PresentationPhase.FIRST_HALF
            DomainPhase.BACK_HALF -> PresentationPhase.BACK_HALF
            // 앱 enum 을 바꾸지 않도록 리버스모드는 기존 '자금소진' 으로 보낸다 (앱을 먼저 배포하지 않아도 된다)
            DomainPhase.REVERSE -> PresentationPhase.EXHAUSTED
        }

        return InvestmentStatusResponse(
            ticker = status.ticker,
            fullName = status.fullName,
            currentPrice = currentPrice,
            dailyChangeRate = dailyChangeRate,
            isDayMarket = isDayMarket,
            tValue = status.tValue,
            totalDivision = status.division,
            starPercent = starPercent,
            phase = tradePhase,
            avgPrice = status.avgPrice,
            quantity = status.quantity,
            profitRate = profitRate,
            profitAmount = profitAmount,
            oneTimeAmount = if (reversePlan != null) status.reverseBuyAmount else status.oneTimeAmount,
            totalInvested = status.totalInvested,
            exchangeRate = exchangeRate,
            capital = status.initialCapital,
            // 리버스모드: 실주문과 같은 계산(최근 5일 종가 평균). 지정가 매도는 없어 0.
            // 첫날은 MOC 매도만 나가므로 매수·매도 가격이 모두 0 이다
            nextSellStarPrice = if (reversePlan != null) reversePlan.sellOrders.firstOrNull()?.price ?: 0.0 else status.starSellPrice,
            nextSellTargetPrice = if (reversePlan != null) 0.0 else status.targetSellPrice,
            nextBuyStarPrice = if (reversePlan != null) reversePlan.buyOrders.firstOrNull()?.price ?: 0.0 else status.getBuyPrice(currentPrice),
            realizedProfit = status.realizedTotalProfit
        )
    }
}
