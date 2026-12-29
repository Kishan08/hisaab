package app.hisaab.di

import app.hisaab.notifications.BudgetNotifier
import app.hisaab.notifications.Notifier
import app.hisaab.sms.DetectionNotifier
import dagger.Binds
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import javax.inject.Qualifier
import javax.inject.Singleton

/** Work that must outlive a screen or a broadcast receiver call (SMS processing, inbox scans). */
@Qualifier
@Retention(AnnotationRetention.BINARY)
annotation class ApplicationScope

@Module
@InstallIn(SingletonComponent::class)
object AppScopeModule {
    @Provides @Singleton @ApplicationScope
    fun applicationScope(): CoroutineScope = CoroutineScope(
        // Without a handler, one failed background job would crash the whole app.
        SupervisorJob() + Dispatchers.Default + CoroutineExceptionHandler { _, e -> logFailure("Background work", e) },
    )
}

@Module
@InstallIn(SingletonComponent::class)
abstract class NotifierModule {
    @Binds abstract fun detectionNotifier(impl: Notifier): DetectionNotifier
    @Binds abstract fun budgetNotifier(impl: Notifier): BudgetNotifier
}
