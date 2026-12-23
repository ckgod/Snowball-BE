package com.ckgod.domain.model

import java.time.LocalDate

/** 하루 정규장 종가. [date] 는 미국 거래일 */
data class DailyClose(
    val date: LocalDate,
    val close: Double
)
