package com.ckgod.kis.response

import com.ckgod.domain.model.DailyClose
import com.ckgod.kis.KisApiException
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import java.time.LocalDate
import java.time.format.DateTimeFormatter

@Serializable
data class KisDailyPriceResponse(
    @SerialName("rt_cd") val returnCode: String,
    @SerialName("msg_cd") val messageCode: String = "",
    @SerialName("msg1") val message: String = "",
    @SerialName("output2") val rows: List<Row> = emptyList()
) {
    @Serializable
    data class Row(
        @SerialName("xymd") val date: String = "",
        @SerialName("clos") val close: String = ""
    )

    fun toDomain(): List<DailyClose> {
        if (returnCode != "0") {
            throw KisApiException("일별 시세 조회 실패 [$messageCode] $message")
        }
        return rows.filter { it.date.isNotBlank() && it.close.isNotBlank() }
            .map { DailyClose(LocalDate.parse(it.date.trim(), DateTimeFormatter.BASIC_ISO_DATE), it.close.kisNumber()) }
            .sortedBy { it.date }
    }
}
