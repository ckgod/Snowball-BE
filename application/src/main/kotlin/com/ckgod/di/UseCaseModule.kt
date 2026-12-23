package com.ckgod.di

import com.ckgod.domain.usecase.BacktestUseCase
import com.ckgod.domain.usecase.PlaceStrategyOrdersUseCase
import com.ckgod.domain.usecase.GetCurrentPriceUseCase
import com.ckgod.domain.usecase.GetStockPriceHistoryUseCase
import com.ckgod.domain.usecase.ManageOrdersUseCase
import com.ckgod.domain.usecase.OrderRejectionChecker
import com.ckgod.domain.usecase.PlaceOrderUseCase
import com.ckgod.domain.usecase.SyncStrategyUseCase
import org.koin.dsl.module

val useCaseModule = module {
    single<GetCurrentPriceUseCase> { GetCurrentPriceUseCase(get()) }

    single<SyncStrategyUseCase> { SyncStrategyUseCase(get(), get(), get(), get()) }

    single<OrderRejectionChecker> { OrderRejectionChecker(get()) }

    single<PlaceStrategyOrdersUseCase> { PlaceStrategyOrdersUseCase(get(), get(), get(), get(), get(), get(), get()) }

    single<GetStockPriceHistoryUseCase> { GetStockPriceHistoryUseCase(get()) }

    single<BacktestUseCase> { BacktestUseCase(get()) }

    single<ManageOrdersUseCase> { ManageOrdersUseCase(get(), get(), get()) }

    single<PlaceOrderUseCase> { PlaceOrderUseCase(get(), get(), get(), get(), get()) }
}