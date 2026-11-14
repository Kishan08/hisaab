package app.hisaab.di

import android.content.Context
import androidx.room.Room
import app.hisaab.data.database.HisaabDatabase
import app.hisaab.data.database.DatabaseEncryption
import app.hisaab.data.database.DatabaseKeyStore
import app.hisaab.data.database.SeedCallback
import app.hisaab.data.database.hisaabMigrations
import net.zetetic.database.sqlcipher.SupportOpenHelperFactory
import app.hisaab.data.repository.RoomAccountRepository
import app.hisaab.data.repository.RoomCategoryRepository
import app.hisaab.data.repository.RoomMerchantRuleRepository
import app.hisaab.data.repository.RoomTransactionRepository
import app.hisaab.data.repository.RoomTxnGroupRepository
import app.hisaab.domain.repository.AccountRepository
import app.hisaab.domain.repository.CategoryRepository
import app.hisaab.domain.repository.MerchantRuleRepository
import app.hisaab.domain.repository.TransactionRepository
import app.hisaab.domain.repository.TxnGroupRepository
import dagger.Binds
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import javax.inject.Singleton

/**
 * The system clock in the phone's time zone at the moment of each call. Clock.systemDefaultZone() fixes the zone
 * when it is created, so after the user travels new transactions would get the old zone (and maybe the wrong month).
 */
object SystemZoneClock : Clock() {
    override fun getZone(): ZoneId = ZoneId.systemDefault()
    override fun withZone(zone: ZoneId): Clock = system(zone)
    override fun instant(): Instant = Instant.now()
}

@Module
@InstallIn(SingletonComponent::class)
object DatabaseModule {

    @Provides
    @Singleton
    fun provideClock(): Clock = SystemZoneClock

    // Encrypted with SQLCipher (AES-256); the key is wrapped by an Android Keystore key (see DatabaseKeyStore).
    // No destructive fallback: a missing migration must crash, not wipe data.
    @Provides
    @Singleton
    fun provideDatabase(@ApplicationContext context: Context, clock: Clock): HisaabDatabase {
        val key = DatabaseKeyStore(context).getOrCreate()
        DatabaseEncryption.prepare(context, HisaabDatabase.NAME, key)
        return Room.databaseBuilder(context, HisaabDatabase::class.java, HisaabDatabase.NAME)
            .openHelperFactory(SupportOpenHelperFactory(DatabaseEncryption.passphrase(key)))
            .addCallback(SeedCallback(clock))
            .addMigrations(*hisaabMigrations(clock))
            .build()
    }
}

@Module
@InstallIn(SingletonComponent::class)
abstract class RepositoryModule {
    @Binds abstract fun transactions(impl: RoomTransactionRepository): TransactionRepository
    @Binds abstract fun categories(impl: RoomCategoryRepository): CategoryRepository
    @Binds abstract fun accounts(impl: RoomAccountRepository): AccountRepository
    @Binds abstract fun merchantRules(impl: RoomMerchantRuleRepository): MerchantRuleRepository
    @Binds abstract fun groups(impl: RoomTxnGroupRepository): TxnGroupRepository
}
