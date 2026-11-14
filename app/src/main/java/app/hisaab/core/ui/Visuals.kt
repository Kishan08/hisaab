package app.hisaab.core.ui

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ReceiptLong
import androidx.compose.material.icons.automirrored.outlined.TrendingUp
import androidx.compose.material.icons.outlined.AccountBalance
import androidx.compose.material.icons.outlined.AccountBalanceWallet
import androidx.compose.material.icons.outlined.Apartment
import androidx.compose.material.icons.outlined.Build
import androidx.compose.material.icons.outlined.CardGiftcard
import androidx.compose.material.icons.outlined.Category
import androidx.compose.material.icons.outlined.Luggage
import androidx.compose.material.icons.outlined.Event
import androidx.compose.material.icons.outlined.LocalMall
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.Celebration
import androidx.compose.material.icons.outlined.Checkroom
import androidx.compose.material.icons.outlined.ChildCare
import androidx.compose.material.icons.outlined.CreditCard
import androidx.compose.material.icons.outlined.DirectionsCar
import androidx.compose.material.icons.outlined.ElectricBolt
import androidx.compose.material.icons.outlined.FitnessCenter
import androidx.compose.material.icons.outlined.Flight
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Laptop
import androidx.compose.material.icons.outlined.LocalBar
import androidx.compose.material.icons.outlined.LocalCafe
import androidx.compose.material.icons.outlined.LocalGasStation
import androidx.compose.material.icons.outlined.LocalGroceryStore
import androidx.compose.material.icons.outlined.MedicalServices
import androidx.compose.material.icons.outlined.Movie
import androidx.compose.material.icons.outlined.Payments
import androidx.compose.material.icons.outlined.Pets
import androidx.compose.material.icons.outlined.PhoneAndroid
import androidx.compose.material.icons.outlined.Redeem
import androidx.compose.material.icons.outlined.RequestQuote
import androidx.compose.material.icons.outlined.Restaurant
import androidx.compose.material.icons.outlined.Savings
import androidx.compose.material.icons.outlined.School
import androidx.compose.material.icons.outlined.ShoppingBag
import androidx.compose.material.icons.outlined.Spa
import androidx.compose.material.icons.outlined.SportsEsports
import androidx.compose.material.icons.outlined.Storefront
import androidx.compose.material.icons.outlined.Subscriptions
import androidx.compose.material.icons.outlined.SwapHoriz
import androidx.compose.material.icons.outlined.Train
import androidx.compose.material.icons.outlined.TwoWheeler
import androidx.compose.material.icons.outlined.VolunteerActivism
import androidx.compose.material.icons.outlined.WaterDrop
import androidx.compose.material.icons.outlined.Wifi
import androidx.compose.material.icons.outlined.Work
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.vector.ImageVector
import app.hisaab.core.designsystem.theme.CategoryTone
import app.hisaab.core.designsystem.theme.HisaabThemeExt
import app.hisaab.core.designsystem.theme.TonePair
import app.hisaab.core.model.AccountType
import app.hisaab.core.model.PaymentMethod
import app.hisaab.core.model.TxnSource
import app.hisaab.core.model.TxnStatus
import app.hisaab.core.model.TxnType

/** Icon keys stored on categories/accounts. Keys are stable; only the picture may change. */
object AppIcons {
    val all: List<Pair<String, ImageVector>> = listOf(
        "restaurant" to Icons.Outlined.Restaurant,
        "local_cafe" to Icons.Outlined.LocalCafe,
        "local_grocery_store" to Icons.Outlined.LocalGroceryStore,
        "directions_car" to Icons.Outlined.DirectionsCar,
        "two_wheeler" to Icons.Outlined.TwoWheeler,
        "train" to Icons.Outlined.Train,
        "local_gas_station" to Icons.Outlined.LocalGasStation,
        "shopping_bag" to Icons.Outlined.ShoppingBag,
        "checkroom" to Icons.Outlined.Checkroom,
        "receipt_long" to Icons.AutoMirrored.Outlined.ReceiptLong,
        "electric_bolt" to Icons.Outlined.ElectricBolt,
        "water_drop" to Icons.Outlined.WaterDrop,
        "wifi" to Icons.Outlined.Wifi,
        "phone_android" to Icons.Outlined.PhoneAndroid,
        "home" to Icons.Outlined.Home,
        "apartment" to Icons.Outlined.Apartment,
        "build" to Icons.Outlined.Build,
        "medical_services" to Icons.Outlined.MedicalServices,
        "fitness_center" to Icons.Outlined.FitnessCenter,
        "spa" to Icons.Outlined.Spa,
        "movie" to Icons.Outlined.Movie,
        "sports_esports" to Icons.Outlined.SportsEsports,
        "local_bar" to Icons.Outlined.LocalBar,
        "celebration" to Icons.Outlined.Celebration,
        "flight" to Icons.Outlined.Flight,
        "school" to Icons.Outlined.School,
        "child_care" to Icons.Outlined.ChildCare,
        "pets" to Icons.Outlined.Pets,
        "laptop" to Icons.Outlined.Laptop,
        "subscriptions" to Icons.Outlined.Subscriptions,
        "account_balance" to Icons.Outlined.AccountBalance,
        "request_quote" to Icons.Outlined.RequestQuote,
        "redeem" to Icons.Outlined.Redeem,
        "card_giftcard" to Icons.Outlined.CardGiftcard,
        "volunteer_activism" to Icons.Outlined.VolunteerActivism,
        "work" to Icons.Outlined.Work,
        "storefront" to Icons.Outlined.Storefront,
        "savings" to Icons.Outlined.Savings,
        "trending_up" to Icons.AutoMirrored.Outlined.TrendingUp,
        "payments" to Icons.Outlined.Payments,
        "credit_card" to Icons.Outlined.CreditCard,
        "account_balance_wallet" to Icons.Outlined.AccountBalanceWallet,
        "category" to Icons.Outlined.Category,
        "folder" to Icons.Outlined.Folder,
        "local_mall" to Icons.Outlined.LocalMall,
        "event" to Icons.Outlined.Event,
        "luggage" to Icons.Outlined.Luggage,
    )
    private val byKey = all.toMap()

    fun forKey(key: String?): ImageVector = byKey[key] ?: Icons.Outlined.Category

    val transfer: ImageVector get() = Icons.Outlined.SwapHoriz

    fun forAccountType(type: AccountType): ImageVector = when (type) {
        AccountType.SAVINGS, AccountType.CURRENT -> Icons.Outlined.AccountBalance
        AccountType.CREDIT_CARD -> Icons.Outlined.CreditCard
        AccountType.CASH -> Icons.Outlined.Payments
        AccountType.WALLET -> Icons.Outlined.AccountBalanceWallet
        AccountType.OTHER -> Icons.Outlined.Savings
    }
}

fun toneOf(key: String?): CategoryTone = CategoryTone.entries.firstOrNull { it.name == key } ?: CategoryTone.SLATE

@Composable
fun tonePair(key: String?): TonePair = HisaabThemeExt.colors.tone(toneOf(key))

val TxnType.label: String
    get() = when (this) {
        TxnType.EXPENSE -> "Expense"
        TxnType.INCOME -> "Income"
        TxnType.REFUND -> "Refund"
        TxnType.TRANSFER -> "Transfer"
        TxnType.EXCLUDED -> "Not counted"
    }

val PaymentMethod.label: String
    get() = when (this) {
        PaymentMethod.UPI -> "UPI"
        PaymentMethod.DEBIT_CARD -> "Debit card"
        PaymentMethod.CREDIT_CARD -> "Credit card"
        PaymentMethod.CASH -> "Cash"
        PaymentMethod.BANK_TRANSFER -> "Bank transfer"
        PaymentMethod.OTHER -> "Other"
    }

val AccountType.label: String
    get() = when (this) {
        AccountType.SAVINGS -> "Savings"
        AccountType.CURRENT -> "Current"
        AccountType.CREDIT_CARD -> "Credit card"
        AccountType.CASH -> "Cash"
        AccountType.WALLET -> "Wallet"
        AccountType.OTHER -> "Other"
    }

val TxnSource.label: String
    get() = when (this) {
        TxnSource.SMS -> "From SMS"
        TxnSource.MANUAL -> "Added by you"
        TxnSource.IMPORT -> "Imported"
        TxnSource.BACKUP -> "Restored from backup"
    }

val TxnStatus.label: String
    get() = when (this) {
        TxnStatus.VERIFIED -> "Confirmed"
        TxnStatus.UNVERIFIED -> "Needs confirming"
        TxnStatus.IGNORED -> "Ignored"
    }
