package com.ckgod.database

import org.jetbrains.exposed.v1.core.Table

/**
 * investment_status 테이블
 *
 * 단일 행만 존재 (ticker 기준)
 */
object InvestmentStatusTable : Table("investment_status") {
    val ticker = varchar("ticker", 20)                        // 종목명
    val fullName = varchar("full_name", 100).nullable()       // 종목 풀네임
    val totalInvested = double("total_invested")                     // 매수 누적액
    val oneTimeAmount = double("one_time_amount")                    // 1회 매수금 (V4 는 잔금/(분할-T) 계산값을 표시용으로 남김)
    val initialCapital = double("initial_capital")                   // 원금
    val division = integer("division").default(40)       // 분할 수
    val avgPrice = double("avg_price")                               // 평단가
    val quantity = integer("quantity").default(0)        // 보유 수량
    val targetRate = double("target_rate")                           // 기준 %
    val updatedAt = varchar("updated_at", 50)                 // 갱신 시간
    val realizedTotalProfit = double("realized_total_profit")        // 총 실현 손익
    val starMode = varchar("star_mode", 10).default("P2_3")          // 별 모드
    val tValue = double("t_value").default(0.0)                      // 진행 회차 T (체결로 갱신)
    val cash = double("cash").default(0.0)                           // 종목 몫 잔금
    val mode = varchar("mode", 10).default("NORMAL")                 // NORMAL, REVERSE
    val reverseDays = integer("reverse_days").default(0)             // 리버스모드 주문일 수
    val lastSettledDate = varchar("last_settled_date", 10).nullable().default(null) // 마지막 정산 주문일

    override val primaryKey = PrimaryKey(ticker)
}
