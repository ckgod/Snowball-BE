package com.ckgod.domain.usecase

import com.ckgod.domain.model.InvestmentStatus
import com.ckgod.domain.model.OrderSide
import com.ckgod.domain.model.OrderStatus
import com.ckgod.domain.repository.AccountRepository
import com.ckgod.domain.repository.ExecutionRepository
import com.ckgod.domain.repository.InvestmentStatusRepository
import com.ckgod.domain.repository.TradeHistoryRepository
import com.ckgod.domain.strategy.StrategySettlement
import com.ckgod.domain.utils.systemKstClock
import com.ckgod.domain.utils.toKisDate
import org.slf4j.LoggerFactory
import java.time.Clock
import java.time.LocalDate
import java.time.LocalDateTime

/**
 * 종목 정산 UseCase
 */
class SyncStrategyUseCase(
    private val accountRepository: AccountRepository,
    private val investmentStatusRepository: InvestmentStatusRepository,
    private val executionRepository: ExecutionRepository,
    private val historyRepository: TradeHistoryRepository,
    private val clock: Clock = systemKstClock
) {
    private val logger = LoggerFactory.getLogger(SyncStrategyUseCase::class.java)

    suspend operator fun invoke(ticker: String? = null): List<SyncResult> {
        logger.info("[SyncStrategy] 시작 - ticker: ${ticker ?: "전체"}")
        // 새벽 정산은 전날(KST) 18:05 에 낸 주문의 결과를 반영한다
        val yesterday = LocalDate.now(clock).minusDays(1)

        val targets = if (ticker != null) {
            val status = investmentStatusRepository.get(ticker)
            if (status != null) listOf(status) else emptyList()
        } else {
            investmentStatusRepository.findAll()
        }

        logger.info("[SyncStrategy] 대상 종목: ${targets.size}개")

        // 지난 정산이 실패했거나 서버가 꺼져 있던 날까지 한꺼번에 반영한다
        val unsettledDates = targets.associate { it.ticker to unsettledDates(it, yesterday) }
        syncOrderExecution(from = unsettledDates.values.flatten().minOrNull() ?: yesterday, to = yesterday)

        return targets.mapNotNull { status ->
            try {
                syncSingle(status, unsettledDates.getValue(status.ticker))
            } catch (e: Exception) {
                logger.error("[SyncStrategy] [${status.ticker}] 정산 실패", e)
                null // 실패한 종목은 제외
            }
        }
    }

    /** 아직 T·잔금에 반영하지 않은 주문일 (오래된 순). 정산한 적이 없으면 어제만 */
    private fun unsettledDates(status: InvestmentStatus, yesterday: LocalDate): List<LocalDate> {
        val first = status.lastSettledDate?.let { LocalDate.parse(it).plusDays(1) } ?: yesterday
        return generateSequence(first) { it.plusDays(1) }.takeWhile { it <= yesterday }.toList()
    }

    private suspend fun syncOrderExecution(from: LocalDate, to: LocalDate) {
        val executionList = executionRepository.getExecutionList(from.toKisDate(), to.toKisDate())
        executionList.forEach { execution ->
            // 거래소가 거부한 주문을 미체결 취소(CANCELED)와 섞지 않는다
            execution.rejectReason?.let { reason ->
                historyRepository.markRejected(execution.orderNo, OrderRejectionChecker.describeRejection(reason))
                return@forEach
            }
            val status = when {
                execution.isFullyFilled -> OrderStatus.FILLED
                execution.isPartiallyFilled -> OrderStatus.PARTIAL
                else -> OrderStatus.CANCELED
            }
            val realizedAmount = historyRepository.findByOrderNo(execution.orderNo)?.let { history ->
                if (history.orderSide != OrderSide.SELL || status == OrderStatus.CANCELED) return@let null
                // 평단을 모르는 매도는 매도 대금 전체가 수익으로 잡혀 1회 매수금이 부풀므로 손익을 넣지 않는다
                if (history.avgPrice <= 0.0) {
                    logger.warn("[SyncStrategy] ${execution.orderNo} 매도 평단 없음 - 실현 손익 미반영")
                    return@let null
                }
                (execution.filledPrice - history.avgPrice) * execution.filledQuantity
            }
            historyRepository.updateOrderStatus(
                execution.orderNo,
                status = status,
                filledQuantity = execution.filledQuantity.toInt(),
                filledPrice = execution.filledPrice,
                filledTime = LocalDateTime.now(clock),
                realizedProfitAmount = realizedAmount
            )
        }
    }

    private suspend fun syncSingle(currentStatus: InvestmentStatus, orderDates: List<LocalDate>): SyncResult? {
        val ticker = currentStatus.ticker

        val balance = accountRepository.getBalance(ticker)
        if (balance == null) {
            logger.warn("[SyncStrategy] [$ticker] 계좌에 보유 종목 없음")
        }

        val totalInvested = balance?.investedAmount ?: 0.0
        val avgPrice = balance?.avgPrice ?: 0.0
        val quantity = balance?.quantity?.toInt() ?: 0

        val ordersByDate = orderDates.associateWith { historyRepository.findByOrderDate(ticker, it) }
        // 체결 내역에 없는 주문을 미체결로 보고 넘어가면 그 체결은 다시 반영할 기회가 없다. 다음 정산으로 미룬다
        val unknown = ordersByDate.values.flatten().filter { it.role != null && it.status == OrderStatus.PENDING }
        check(unknown.isEmpty()) { "체결 결과를 받지 못한 주문 ${unknown.size}건: ${unknown.map { it.orderNo }}" }
        if (orderDates.size > 1) logger.warn("[SyncStrategy] [$ticker] 밀린 정산을 함께 반영: $orderDates")

        val dailyProfit = ordersByDate.values.flatten().sumOf { history -> history.realizedProfitAmount }
        logger.info("[SyncStrategy] [$ticker] 일일 수익: $dailyProfit")

        val accountUpdated = currentStatus.updateFromAccount(
            name = balance?.name,
            totalInvested = totalInvested,
            avgPrice = avgPrice,
            quantity = quantity,
            dailyProfit = dailyProfit,
            updatedAt = LocalDateTime.now(clock)
        )
        // T·잔금은 체결된 전략 주문의 역할로 갱신한다 (V4.0)
        val updatedStatus = ordersByDate.entries.fold(accountUpdated) { settled, (date, orders) ->
            StrategySettlement.settle(settled, orders, date.toString())
        }

        try {
            investmentStatusRepository.save(updatedStatus)
            logger.info("[SyncStrategy] [$ticker] 정산 완료 - T값: ${"%.4f".format(updatedStatus.tValue)}, 잔금: ${"%.2f".format(updatedStatus.cash)}, 별%: ${"%.2f".format(updatedStatus.starPercent)}%")
        } catch (e: Exception) {
            logger.error("[SyncStrategy] [$ticker] DB 저장 실패", e)
            throw e
        }

        return SyncResult(
            ticker = ticker,
            before = currentStatus,
            after = updatedStatus,
            dailyProfit = dailyProfit
        )
    }

    data class SyncResult(
        val ticker: String,
        val before: InvestmentStatus,
        val after: InvestmentStatus,
        val dailyProfit: Double
    )
}
