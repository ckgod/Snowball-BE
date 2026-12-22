package com.ckgod

import org.slf4j.LoggerFactory
import com.ckgod.database.DatabaseFactory
import com.ckgod.di.configureKoin
import com.ckgod.domain.repository.AccountRepository
import com.ckgod.domain.repository.InvestmentStatusRepository
import com.ckgod.domain.repository.StockPriceHistoryRepository
import com.ckgod.domain.repository.StockRepository
import com.ckgod.domain.repository.TradeHistoryRepository
import com.ckgod.domain.usecase.BacktestUseCase
import com.ckgod.domain.usecase.ManageOrdersUseCase
import com.ckgod.domain.usecase.PlaceOrderUseCase
import com.ckgod.presentation.config.OrderGuard
import com.ckgod.domain.usecase.GetCurrentPriceUseCase
import com.ckgod.domain.usecase.GetStockPriceHistoryUseCase
import com.ckgod.presentation.config.configureAuthPlugin
import com.ckgod.presentation.config.configureRateLimiter
import com.ckgod.presentation.config.configureSerialization
import com.ckgod.presentation.routing.configureRouting
import com.ckgod.scheduler.SchedulerService
import io.ktor.server.application.*
import io.ktor.server.engine.*
import io.ktor.server.netty.*
import org.koin.ktor.ext.get
import org.koin.ktor.ext.inject

lateinit var simpleScheduler: SchedulerService

fun main() {
    val server = embeddedServer(Netty, port = 8080, module = Application::mainModule)

    Runtime.getRuntime().addShutdownHook(Thread {
        LoggerFactory.getLogger("Application").info("서버 종료 중...")
        if (::simpleScheduler.isInitialized) {
            simpleScheduler.stop()
        }
    })

    server.start(wait = true)
}

fun Application.mainModule() {
    configureKoin()

    DatabaseFactory.init()

    val config = environment.config
    val apiKey = config.property("api.key").getString()
    val maxRequests = config.property("api.rateLimit.maxRequests").getString().toInt()
    val windowSeconds = config.property("api.rateLimit.windowSeconds").getString().toLong()

    configureAuthPlugin(apiKey)
    configureRateLimiter(maxRequests, windowSeconds)
    configureSerialization()

    val getCurrentPriceUseCase: GetCurrentPriceUseCase by inject()
    val getStockPriceHistoryUseCase: GetStockPriceHistoryUseCase by inject()
    val backtestUseCase: BacktestUseCase by inject()
    val investmentStatusRepository by inject<InvestmentStatusRepository>()
    val tradeHistoryRepository by inject<TradeHistoryRepository>()
    val stockRepository by inject<StockRepository>()
    val priceHistoryRepository by inject<StockPriceHistoryRepository>()
    val accountRepository by inject<AccountRepository>()
    val manageOrdersUseCase: ManageOrdersUseCase by inject()
    val placeOrderUseCase: PlaceOrderUseCase by inject()

    // 정정·취소용 별도 키. 없으면 주문 API 는 503 으로 닫힌다.
    val orderGuard = OrderGuard(orderKey = System.getenv("ORDER_API_KEY"))
    log.info("주문 API: ${if (orderGuard.enabled) "활성" else "비활성 (ORDER_API_KEY 미설정)"}")

    simpleScheduler = get()
    simpleScheduler.start()

    configureRouting(
        getCurrentPriceUseCase = getCurrentPriceUseCase,
        getStockPriceHistoryUseCase = getStockPriceHistoryUseCase,
        investmentStatusRepository = investmentStatusRepository,
        tradeHistoryRepository = tradeHistoryRepository,
        stockRepository = stockRepository,
        priceHistoryRepository = priceHistoryRepository,
        accountRepository = accountRepository,
        backtestUseCase = backtestUseCase,
        manageOrdersUseCase = manageOrdersUseCase,
        placeOrderUseCase = placeOrderUseCase,
        orderGuard = orderGuard
    )
}
