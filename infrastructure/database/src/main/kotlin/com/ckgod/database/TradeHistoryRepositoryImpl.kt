package com.ckgod.database

import com.ckgod.domain.model.OrderRole
import com.ckgod.domain.model.OrderSide
import com.ckgod.domain.model.OrderStatus
import com.ckgod.domain.model.OrderType
import com.ckgod.domain.model.TradeHistory
import com.ckgod.domain.repository.TradeHistoryRepository
import org.jetbrains.exposed.v1.core.ResultRow
import org.jetbrains.exposed.v1.core.SortOrder
import org.jetbrains.exposed.v1.core.and
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.core.greaterEq
import org.jetbrains.exposed.v1.core.less
import org.jetbrains.exposed.v1.jdbc.insert
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import org.jetbrains.exposed.v1.jdbc.update
import java.time.LocalDate
import java.time.LocalDateTime

/**
 * TradeHistory Repository 구현체
 */
class TradeHistoryRepositoryImpl : TradeHistoryRepository {

    override suspend fun save(history: TradeHistory): TradeHistory = transaction {
        val id = TradeHistoryTable.insert {
            it[ticker] = history.ticker
            it[orderNo] = history.orderNo
            it[orderSide] = history.orderSide.name
            it[orderType] = history.orderType.name
            it[orderPrice] = history.orderPrice
            it[orderQuantity] = history.orderQuantity
            it[orderTime] = history.orderTime
            it[crashRate] = history.crashRate
            it[status] = history.status.name
            it[filledQuantity] = history.filledQuantity
            it[filledPrice] = history.filledPrice
            it[filledTime] = history.filledTime
            it[tValue] = history.tValue
            it[createdAt] = history.createdAt
            it[updatedAt] = history.updatedAt
            it[avgPrice] = history.avgPrice
            it[realizedPropitAmount] = history.realizedProfitAmount
            it[failReason] = history.failReason?.take(500)
            it[isManual] = history.isManual
            it[orderRole] = history.role?.name
        } get TradeHistoryTable.id

        history.copy(id = id)
    }

    override suspend fun updateOrderStatus(
        orderNo: String,
        status: OrderStatus,
        filledQuantity: Int,
        filledPrice: Double,
        filledTime: LocalDateTime,
        realizedProfitAmount: Double?,
    ) {
        transaction {
            TradeHistoryTable.update({ TradeHistoryTable.orderNo eq orderNo }) {
                it[TradeHistoryTable.status] = status.name
                it[TradeHistoryTable.filledQuantity] = filledQuantity
                it[TradeHistoryTable.filledPrice] = filledPrice
                it[TradeHistoryTable.filledTime] = filledTime
                it[updatedAt] = LocalDateTime.now()
                realizedProfitAmount?.let { amount -> it[realizedPropitAmount] = amount }
            }
        }
    }

    override suspend fun updateStatus(orderNo: String, status: OrderStatus) {
        transaction {
            TradeHistoryTable.update({ TradeHistoryTable.orderNo eq orderNo }) {
                it[TradeHistoryTable.status] = status.name
                it[updatedAt] = LocalDateTime.now()
            }
        }
    }

    override suspend fun markRejected(orderNo: String, reason: String) {
        transaction {
            TradeHistoryTable.update({ TradeHistoryTable.orderNo eq orderNo }) {
                it[status] = OrderStatus.REJECTED.name
                it[failReason] = reason.take(500)
                it[updatedAt] = LocalDateTime.now()
            }
        }
    }

    override suspend fun findByOrderNo(orderNo: String): TradeHistory? = transaction {
        TradeHistoryTable.selectAll()
            .where { TradeHistoryTable.orderNo eq orderNo }
            .singleOrNull()
            ?.toTradeHistory()
    }

    override suspend fun findByTicker(ticker: String, limit: Int): List<TradeHistory> = transaction {
        TradeHistoryTable.selectAll()
            .where { TradeHistoryTable.ticker eq ticker }
            .orderBy(TradeHistoryTable.orderTime to SortOrder.DESC)
            .limit(limit)
            .map { it.toTradeHistory() }
    }

    override suspend fun findAll(limit: Int): List<TradeHistory> = transaction {
        TradeHistoryTable.selectAll()
            .orderBy(TradeHistoryTable.orderTime to SortOrder.DESC)
            .limit(limit)
            .map { it.toTradeHistory() }
    }

    override suspend fun findPendingOrders(): List<TradeHistory> = transaction {
        TradeHistoryTable.selectAll()
            .where { TradeHistoryTable.status eq OrderStatus.PENDING.name }
            .orderBy(TradeHistoryTable.orderTime to SortOrder.DESC)
            .map { it.toTradeHistory() }
    }

    override suspend fun findByOrderDate(ticker: String, date: LocalDate): List<TradeHistory> = transaction {
        val dayStart = date.atStartOfDay()
        val dayEnd = date.plusDays(1).atStartOfDay()

        TradeHistoryTable.selectAll()
            .where {
                (TradeHistoryTable.ticker eq ticker) and
                (TradeHistoryTable.orderTime greaterEq dayStart) and
                (TradeHistoryTable.orderTime less dayEnd)
            }
            .orderBy(TradeHistoryTable.orderTime to SortOrder.DESC)
            .map { it.toTradeHistory() }
    }

    private fun ResultRow.toTradeHistory(): TradeHistory {
        return TradeHistory(
            id = this[TradeHistoryTable.id],
            ticker = this[TradeHistoryTable.ticker],
            orderNo = this[TradeHistoryTable.orderNo],
            orderSide = OrderSide.valueOf(this[TradeHistoryTable.orderSide]),
            orderType = OrderType.valueOf(this[TradeHistoryTable.orderType]),
            orderPrice = this[TradeHistoryTable.orderPrice],
            orderQuantity = this[TradeHistoryTable.orderQuantity],
            orderTime = this[TradeHistoryTable.orderTime],
            status = OrderStatus.valueOf(this[TradeHistoryTable.status]),
            filledQuantity = this[TradeHistoryTable.filledQuantity],
            filledPrice = this[TradeHistoryTable.filledPrice],
            filledTime = this[TradeHistoryTable.filledTime],
            tValue = this[TradeHistoryTable.tValue],
            crashRate = this[TradeHistoryTable.crashRate],
            createdAt = this[TradeHistoryTable.createdAt],
            updatedAt = this[TradeHistoryTable.updatedAt],
            avgPrice = this[TradeHistoryTable.avgPrice],
            realizedProfitAmount = this[TradeHistoryTable.realizedPropitAmount],
            failReason = this[TradeHistoryTable.failReason],
            isManual = this[TradeHistoryTable.isManual],
            role = this[TradeHistoryTable.orderRole]?.let { name -> OrderRole.entries.firstOrNull { it.name == name } }
        )
    }
}
