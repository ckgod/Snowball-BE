package com.ckgod.database

import com.ckgod.domain.model.InvestmentStatus
import com.ckgod.domain.model.StarMode
import com.ckgod.domain.model.StrategyMode
import com.ckgod.domain.repository.InvestmentStatusRepository
import org.jetbrains.exposed.v1.core.ResultRow
import org.jetbrains.exposed.v1.core.SortOrder
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import org.jetbrains.exposed.v1.jdbc.upsert

/**
 * InvestmentStatus Repository 구현체
 */
class InvestmentStatusRepositoryImpl : InvestmentStatusRepository {

    override suspend fun findAll(): List<InvestmentStatus> = transaction {
        InvestmentStatusTable.selectAll()
            .orderBy(InvestmentStatusTable.totalInvested to SortOrder.DESC)
            .map { it.toInvestmentStatus() }
    }

    override suspend fun get(ticker: String): InvestmentStatus? = transaction {
        InvestmentStatusTable.selectAll()
            .where { InvestmentStatusTable.ticker eq ticker }
            .singleOrNull()
            ?.toInvestmentStatus()
    }

    override suspend fun save(status: InvestmentStatus): InvestmentStatus = transaction {
        InvestmentStatusTable.upsert {
            it[ticker] = status.ticker
            it[fullName] = status.fullName
            it[totalInvested] = status.totalInvested
            it[oneTimeAmount] = status.oneTimeAmount
            it[initialCapital] = status.initialCapital
            it[division] = status.division
            it[avgPrice] = status.avgPrice
            it[quantity] = status.quantity
            it[targetRate] = status.targetRate
            it[updatedAt] = status.updatedAt
            it[realizedTotalProfit] = status.realizedTotalProfit
            it[starMode] = status.starMode.name
            it[tValue] = status.tValue
            it[cash] = status.cash
            it[mode] = status.mode.name
            it[reverseDays] = status.reverseDays
            it[lastSettledDate] = status.lastSettledDate
        }
        status
    }

    private fun ResultRow.toInvestmentStatus(): InvestmentStatus {
        return InvestmentStatus(
            ticker = this[InvestmentStatusTable.ticker],
            fullName = this[InvestmentStatusTable.fullName],
            totalInvested = this[InvestmentStatusTable.totalInvested],
            initialCapital = this[InvestmentStatusTable.initialCapital],
            division = this[InvestmentStatusTable.division],
            avgPrice = this[InvestmentStatusTable.avgPrice],
            quantity = this[InvestmentStatusTable.quantity],
            targetRate = this[InvestmentStatusTable.targetRate],
            updatedAt = this[InvestmentStatusTable.updatedAt],
            realizedTotalProfit = this[InvestmentStatusTable.realizedTotalProfit],
            starMode = StarMode.valueOf(this[InvestmentStatusTable.starMode]),
            tValue = this[InvestmentStatusTable.tValue],
            cash = this[InvestmentStatusTable.cash],
            mode = StrategyMode.valueOf(this[InvestmentStatusTable.mode]),
            reverseDays = this[InvestmentStatusTable.reverseDays],
            lastSettledDate = this[InvestmentStatusTable.lastSettledDate],
        )
    }
}
