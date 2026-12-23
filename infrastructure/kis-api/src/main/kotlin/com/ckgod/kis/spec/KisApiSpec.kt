package com.ckgod.kis.spec

import com.ckgod.kis.config.KisMode
import io.ktor.http.*

sealed class KisApiSpec(
    val method: HttpMethod,
    val path: String,
    private val realTrId: String,
    private val mockTrId: String,
    val description: String
) {
    fun getTrId(mode: KisMode): String = when (mode) {
        KisMode.REAL -> realTrId
        KisMode.MOCK -> mockTrId
    }

    /**
     * @see <a href="https://apiportal.koreainvestment.com/apiservice-apiservice?/uapi/overseas-price/v1/quotations/price-detail">해외주식 현재가 상세</a>
     */
    data object QuotationPriceDetail : KisApiSpec(
        method = HttpMethod.Get,
        path = "/uapi/overseas-price/v1/quotations/price-detail",
        realTrId = "HHDFS76200200",
        mockTrId = "모의투자 미지원",
        description = "해외주식 현재가 상세"
    ) {
        fun buildQuery(
            userId: String,
            exchange: String,
            stockCode: String
        ): Map<String, String> = mapOf(
            "AUTH" to userId,
            "EXCD" to exchange,
            "SYMB" to stockCode
        )
    }

    /** 해외주식 기간별시세. 최근 100거래일을 최신순으로 준다 */
    data object QuotationDailyPrice : KisApiSpec(
        method = HttpMethod.Get,
        path = "/uapi/overseas-price/v1/quotations/dailyprice",
        realTrId = "HHDFS76240000",
        mockTrId = "HHDFS76240000",
        description = "해외주식 기간별시세"
    ) {
        fun buildQuery(exchange: String, stockCode: String): Map<String, String> = mapOf(
            "AUTH" to "",
            "EXCD" to exchange,
            "SYMB" to stockCode,
            "GUBN" to "0",  // 일별
            "BYMD" to "",   // 비우면 오늘까지
            "MODP" to "0"   // 1 이면 배당만큼 지난 종가를 낮춰 준다
        )
    }

    data object InquireBalance : KisApiSpec(
        method = HttpMethod.Get,
        path = "/uapi/overseas-stock/v1/trading/inquire-balance",
        realTrId = "TTTS3012R",
        mockTrId = "VTTS3012R",
        description = "해외주식 잔고 조회"
    ) {
        fun buildQuery(
            accountNo: String,
            accountCode: String,
            exchange: String = "NASD",
            currency: String = "USD"
        ): Map<String, String> = mapOf(
            "CANO" to accountNo,
            "ACNT_PRDT_CD" to accountCode,
            "OVRS_EXCG_CD" to exchange,
            "TR_CRCY_CD" to currency,
            "CTX_AREA_FK200" to "",
            "CTX_AREA_NK200" to ""
        )
    }

    data object InquirePresentBalance : KisApiSpec(
        method = HttpMethod.Get,
        path = "/uapi/overseas-stock/v1/trading/inquire-present-balance",
        realTrId = "CTRP6504R",
        mockTrId = "VTRP6504R",
        description = "해외주식 체결 기준 현재 잔고 조회"
    ) {
        fun buildQuery(
            accountNo: String,
            accountCode: String
        ): Map<String, String> = mapOf(
            "CANO" to accountNo,
            "ACNT_PRDT_CD" to accountCode,
            "WCRC_FRCR_DVSN_CD" to "02",
            "NATN_CD" to "000",
            "TR_MKET_CD" to "00",
            "INQR_DVSN_CD" to "00"
        )
    }

    data object BuyOrder : KisApiSpec(
        method = HttpMethod.Post,
        path = "/uapi/overseas-stock/v1/trading/order",
        realTrId = "TTTT1002U",
        mockTrId = "VTTT1002U",
        description = "해외주식 매수 주문"
    )

    data object SellOrder : KisApiSpec(
        method = HttpMethod.Post,
        path = "/uapi/overseas-stock/v1/trading/order",
        realTrId = "TTTT1006U",
        mockTrId = "VTTT1001U",
        description = "해외주식 매도 주문"
    )

    data class InquireCCnl(val trCont: String = "") : KisApiSpec(
        method = HttpMethod.Get,
        path = "/uapi/overseas-stock/v1/trading/inquire-ccnl",
        realTrId = "TTTS3035R",
        mockTrId = "VTTS3035R",
        description = "해외주식 주문 체결 내역"
    ) {
        fun buildQuery(
            accountNo: String,
            accountCode: String,
            startDate: String,
            endDate: String,
            fKey: String,
            nKey: String
        ): Map<String, String> = mapOf(
            "CANO" to accountNo,
            "ACNT_PRDT_CD" to accountCode,
            "PDNO" to "%",
            "ORD_STRT_DT" to startDate,
            "ORD_END_DT" to endDate,
            "SLL_BUY_DVSN" to "00",
            "CCLD_NCCS_DVSN" to "00",
            "OVRS_EXCG_CD" to "%",
            "SORT_SQN" to "AS",
            "ORD_DT" to "",
            "ORD_GNO_BRNO" to "",
            "ODNO" to "",
            "CTX_AREA_NK200" to nKey,
            "CTX_AREA_FK200" to fKey
        )
    }

    data object TotalAsset : KisApiSpec(
        method = HttpMethod.Get,
        path = "/uapi/domestic-stock/v1/trading/inquire-account-balance",
        realTrId = "CTRP6548R",
        mockTrId = "미지원",
        description = "투자계좌자산현황조회"
    ) {
        fun buildQuery(
            accountNo: String,
            accountCode: String
        ): Map<String, String> = mapOf(
            "CANO" to accountNo,
            "ACNT_PRDT_CD" to accountCode,
            "INQR_DVSN_1" to "",
            "BSPR_BF_DT_APLY_YN" to ""
        )
    }


    /**
     * 해외주식 미체결내역 [v1_해외주식-005]. 거래소 NASD 로 조회하면 미국 전체가 나온다.
     * 모의투자는 지원하지 않는다.
     */
    data object InquireNccs : KisApiSpec(
        method = HttpMethod.Get,
        path = "/uapi/overseas-stock/v1/trading/inquire-nccs",
        realTrId = "TTTS3018R",
        mockTrId = "모의투자 미지원",
        description = "해외주식 미체결내역"
    ) {
        fun buildQuery(
            accountNo: String,
            accountCode: String,
            fKey: String,
            nKey: String
        ): Map<String, String> = mapOf(
            "CANO" to accountNo,
            "ACNT_PRDT_CD" to accountCode,
            "OVRS_EXCG_CD" to "NASD",
            "SORT_SQN" to "DS",
            "CTX_AREA_FK200" to fKey,
            "CTX_AREA_NK200" to nKey
        )
    }

    /**
     * 해외주식 정정취소주문 [v1_해외주식-003]. RVSE_CNCL_DVSN_CD 01 정정 / 02 취소.
     */
    data object ModifyCancelOrder : KisApiSpec(
        method = HttpMethod.Post,
        path = "/uapi/overseas-stock/v1/trading/order-rvsecncl",
        realTrId = "TTTT1004U",
        mockTrId = "VTTT1004U",
        description = "해외주식 정정취소주문"
    )
}
