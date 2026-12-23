package com.ckgod.kis.response

import com.ckgod.domain.model.DailyClose
import com.ckgod.kis.KisApiException
import kotlinx.serialization.json.Json
import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class KisDailyPriceResponseTest {

    private val json = Json { ignoreUnknownKeys = true }

    @Test
    fun `최신순 응답을 오래된 순 종가로 바꾼다`() {
        val response = json.decodeFromString<KisDailyPriceResponse>(
            """{"output1":{"rsym":"DAMSSOXL","zdiv":"4","nrec":"100"},
                "output2":[{"xymd":"20261222","clos":"38.1500","open":"37.9500"},{"xymd":"20261221","clos":"44.2400"},{"xymd":"","clos":""}],
                "rt_cd":"0","msg_cd":"MCA00000","msg1":"정상처리 되었습니다."}"""
        )
        assertEquals(
            listOf(DailyClose(LocalDate.of(2026, 12, 21), 44.24), DailyClose(LocalDate.of(2026, 12, 22), 38.15)),
            response.toDomain()
        )
    }

    @Test
    fun `조회 실패는 빈 목록이 아니라 예외다`() {
        val response = json.decodeFromString<KisDailyPriceResponse>("""{"rt_cd":"1","msg_cd":"EGW00201","msg1":"초당 거래건수 초과"}""")
        assertFailsWith<KisApiException> { response.toDomain() }
    }
}
