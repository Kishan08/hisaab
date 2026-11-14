package app.hisaab.data.database

import app.hisaab.core.model.CategoryKind
import app.hisaab.core.model.MatchType

/** Default categories and built-in merchant rules inserted when the database is first created. */
object DefaultSeed {

    data class SeedCategory(val id: Long, val name: String, val kind: CategoryKind, val icon: String, val color: String)

    data class SeedRule(val pattern: String, val matchType: MatchType, val categoryId: Long, val priority: Int = BRAND)

    // Fixed ids so built-in rules can reference categories. User categories get ids after these.
    const val FOOD = 1L
    const val GROCERIES = 2L
    const val TRANSPORT = 3L
    const val FUEL = 4L
    const val SHOPPING = 5L
    const val BILLS = 6L
    const val RENT = 7L
    const val HEALTH = 8L
    const val ENTERTAINMENT = 9L
    const val TRAVEL = 10L
    const val EDUCATION = 11L
    const val PERSONAL_CARE = 12L
    const val SUBSCRIPTIONS = 13L
    const val EMI_LOANS = 14L
    const val GIFTS_DONATIONS = 15L
    const val FEES_CHARGES = 16L
    const val OTHER_EXPENSE = 17L

    const val SALARY = 101L
    const val BUSINESS = 102L
    const val INTEREST = 103L
    const val RENTAL_INCOME = 104L
    const val GIFTS_RECEIVED = 105L
    const val OTHER_INCOME = 106L

    val categories = listOf(
        SeedCategory(FOOD, "Food & dining", CategoryKind.EXPENSE, "restaurant", "ORANGE"),
        SeedCategory(GROCERIES, "Groceries", CategoryKind.EXPENSE, "local_grocery_store", "GREEN"),
        SeedCategory(TRANSPORT, "Transport", CategoryKind.EXPENSE, "directions_car", "BLUE"),
        SeedCategory(FUEL, "Fuel", CategoryKind.EXPENSE, "local_gas_station", "YELLOW"),
        SeedCategory(SHOPPING, "Shopping", CategoryKind.EXPENSE, "shopping_bag", "PINK"),
        SeedCategory(BILLS, "Bills & utilities", CategoryKind.EXPENSE, "receipt_long", "TEAL"),
        SeedCategory(RENT, "Rent", CategoryKind.EXPENSE, "home", "VIOLET"),
        SeedCategory(HEALTH, "Health", CategoryKind.EXPENSE, "medical_services", "RED"),
        SeedCategory(ENTERTAINMENT, "Entertainment", CategoryKind.EXPENSE, "movie", "PINK"),
        SeedCategory(TRAVEL, "Travel", CategoryKind.EXPENSE, "flight", "BLUE"),
        SeedCategory(EDUCATION, "Education", CategoryKind.EXPENSE, "school", "VIOLET"),
        SeedCategory(PERSONAL_CARE, "Personal care", CategoryKind.EXPENSE, "spa", "TEAL"),
        SeedCategory(SUBSCRIPTIONS, "Subscriptions", CategoryKind.EXPENSE, "subscriptions", "ORANGE"),
        SeedCategory(EMI_LOANS, "EMI & loans", CategoryKind.EXPENSE, "account_balance", "SLATE"),
        SeedCategory(GIFTS_DONATIONS, "Gifts & donations", CategoryKind.EXPENSE, "redeem", "RED"),
        SeedCategory(FEES_CHARGES, "Fees & charges", CategoryKind.EXPENSE, "request_quote", "SLATE"),
        SeedCategory(OTHER_EXPENSE, "Other", CategoryKind.EXPENSE, "category", "SLATE"),

        SeedCategory(SALARY, "Salary", CategoryKind.INCOME, "work", "GREEN"),
        SeedCategory(BUSINESS, "Business", CategoryKind.INCOME, "storefront", "TEAL"),
        SeedCategory(INTEREST, "Interest", CategoryKind.INCOME, "savings", "BLUE"),
        SeedCategory(RENTAL_INCOME, "Rental income", CategoryKind.INCOME, "apartment", "VIOLET"),
        SeedCategory(GIFTS_RECEIVED, "Gifts received", CategoryKind.INCOME, "redeem", "PINK"),
        SeedCategory(OTHER_INCOME, "Other income", CategoryKind.INCOME, "payments", "SLATE"),
    )

    /** Brand names: always beat a shop-type word ("Apollo Pharmacy" is Health because of "apollo", not "pharmacy"). */
    const val BRAND = 0

    /**
     * Shop-type words ("bakery", "kirana", "chemist") catch local businesses no brand list covers. They rank
     * below brands; between two of them the longer phrase wins ("car rental" beats "rental").
     */
    const val SHOP_WORD = -10

    /**
     * Bump when [rules] changes. A database migration then adds the new rules to existing installs
     * (INSERT OR IGNORE), leaving rules the user has learned alone.
     *
     * From version 3 on, users can delete built-in rules in Merchant rules. A future migration must insert only
     * the rules added in that version, not the whole list, or deleted built-in rules would come back.
     */
    const val RULES_VERSION = 2

    private fun MutableList<SeedRule>.brands(categoryId: Long, vararg patterns: String) =
        patterns.forEach { add(SeedRule(it, MatchType.CONTAINS, categoryId, BRAND)) }

    private fun MutableList<SeedRule>.words(categoryId: Long, vararg patterns: String) =
        patterns.forEach { add(SeedRule(it, MatchType.CONTAINS, categoryId, SHOP_WORD)) }

    /** Built-in rules, written for Hisaab. Patterns are normalised (lowercase, single spaces) and match whole words. */
    val rules: List<SeedRule> = buildList {
        // --- brands ---
        brands(FOOD, "swiggy", "zomato", "dominos", "mcdonalds", "kfc", "starbucks", "eatsure", "burger king", "pizza hut",
            "subway", "faasos", "behrouz", "box8", "wow momo", "chaayos", "chai point", "cafe coffee day", "barbeque nation",
            "haldirams", "bikanervala", "theobroma", "baskin robbins", "dunkin", "taco bell", "dineout", "uber eats")
        brands(GROCERIES, "bigbasket", "blinkit", "zepto", "dmart", "jiomart", "jio mart", "instamart", "more retail", "spencers",
            "reliance fresh", "reliance smart", "star bazaar", "big bazaar", "amazon fresh", "flipkart minutes",
            "milkbasket", "country delight", "licious", "freshtohome", "dunzo")
        brands(TRANSPORT, "uber", "ola", "rapido", "namma yatri", "blusmart", "fastag", "dmrc", "bmrcl", "mmrda", "yulu")
        brands(FUEL, "indian oil", "iocl", "hpcl", "bpcl", "bharat petroleum", "hindustan petroleum", "shell", "nayara", "jio bp")
        brands(SHOPPING, "amazon", "flipkart", "myntra", "ajio", "meesho", "nykaa", "tata cliq", "decathlon", "ikea", "croma",
            "reliance digital", "reliance trends", "vijay sales", "lenskart", "firstcry", "pepperfry", "westside", "pantaloons",
            "max fashion", "shoppers stop", "zudio", "uniqlo", "bata", "tanishq", "ola electric", "apollo tyres")
        brands(BILLS, "airtel", "jio", "reliance jio", "vodafone", "bsnl", "bescom", "tata power", "adani electricity",
            "mahanagar gas", "act fibernet", "tata play", "msedcl", "tangedco", "bses", "torrent power",
            "indraprastha gas", "hathway", "dish tv", "sun direct", "indane", "bharat gas", "hp gas")
        brands(HEALTH, "apollo", "pharmeasy", "1mg", "netmeds", "practo", "medplus", "truemeds", "dr lal pathlabs", "thyrocare",
            "metropolis", "healthians", "fortis", "manipal hospitals", "max healthcare")
        brands(ENTERTAINMENT, "bookmyshow", "pvr", "inox", "cinepolis", "paytm insider", "steam", "playstation")
        brands(TRAVEL, "irctc", "makemytrip", "goibibo", "cleartrip", "indigo", "air india", "redbus", "oyo", "ixigo", "akasa",
            "spicejet", "easemytrip", "yatra", "airbnb", "treebo", "fabhotels", "zoomcar", "abhibus")
        brands(SUBSCRIPTIONS, "netflix", "spotify", "hotstar", "jiohotstar", "jiocinema", "prime video", "youtube premium", "sonyliv",
            "zee5", "google one", "icloud", "apple music", "gaana", "audible", "chatgpt", "microsoft 365", "adobe")
        brands(EDUCATION, "udemy", "coursera", "byjus", "unacademy", "physics wallah", "vedantu", "upgrad", "simplilearn", "duolingo")
        brands(PERSONAL_CARE, "urban company", "lakme salon", "naturals salon", "jawed habib", "cult fit", "cultfit")
        brands(EMI_LOANS, "bajaj finance", "bajaj finserv", "hdb financial", "tata capital", "home credit", "muthoot", "manappuram",
            "kreditbee", "moneyview")
        brands(GIFTS_DONATIONS, "giveindia", "ketto", "milaap")
        // Wallets whose names start with a brand above ("amazon pay" would match "amazon"). They name the channel,
        // not the shop, so they file under "Other", meaning "don't guess". PREFIX outranks the brand's CONTAINS rule.
        // Plain wallet names ("paytm", "phonepe") get no rule: one would outrank the shop in "PAYTM*KFC".
        listOf("amazon pay", "ola money", "airtel payments bank", "jio payments bank")
            .forEach { add(SeedRule(it, MatchType.PREFIX, OTHER_EXPENSE, BRAND)) }

        // --- shop-type words ---
        words(FOOD, "restaurant", "restaurants", "cafe", "bakery", "bakers", "sweets", "mithai", "dhaba", "canteen", "mess",
            "tiffin", "bhojanalaya", "caterers", "catering", "biryani", "dosa", "idli", "chai", "tea stall", "coffee", "juice",
            "pizza", "burger", "momos", "chaat", "snacks", "food court", "foods", "ice cream", "eatery", "dining", "pure veg",
            "pub", "brewery")
        words(GROCERIES, "kirana", "provision", "provisions", "general store", "supermarket", "super market", "hypermarket",
            "mart", "grocery", "groceries", "vegetables", "vegetable", "fruits", "sabzi", "dairy", "milk", "meat", "chicken",
            "mutton", "departmental store")
        words(TRANSPORT, "metro", "taxi", "cab", "cabs", "parking", "toll", "toll plaza", "auto rickshaw")
        words(FUEL, "petrol", "petroleum", "fuel", "fuels", "filling station", "service station", "cng", "petrol pump")
        words(SHOPPING, "fashion", "fashions", "garments", "textiles", "clothing", "footwear", "shoes", "electronics", "mobiles",
            "jewellers", "jewellery", "jewelers", "boutique", "furniture", "furnishing", "hardware", "appliances", "watches",
            "opticals", "optical", "toys")
        words(BILLS, "electricity", "discom", "water supply", "jal board", "gas agency", "lpg", "broadband", "fibernet", "dth",
            "recharge", "postpaid", "bill payment", "municipal")
        words(RENT, "rent", "house rent", "rental", "nobroker", "nestaway", "hostel")
        words(TRAVEL, "car rental", "bike rental", "resort", "resorts", "airlines", "airways", "airport", "lodge", "travels",
            "tours", "holidays", "railway", "railways")
        words(HEALTH, "hospital", "hospitals", "clinic", "clinics", "pharmacy", "medical", "medicals", "chemist", "chemists",
            "druggist", "diagnostic", "diagnostics", "pathology", "pathlab", "dental", "dentist", "healthcare", "nursing home",
            "ayurvedic", "homeopathy", "physiotherapy")
        words(ENTERTAINMENT, "cinema", "cinemas", "multiplex", "theatre", "theater", "gaming", "amusement", "water park", "bowling")
        words(EDUCATION, "school", "college", "university", "academy", "institute", "tuition", "tuitions", "coaching", "classes",
            "books", "book depot", "stationery", "stationers", "library", "exam fee")
        words(PERSONAL_CARE, "salon", "saloon", "parlour", "parlor", "spa", "barber", "unisex", "beauty", "cosmetics", "gym",
            "fitness", "yoga")
        words(EMI_LOANS, "emi", "loan", "loans")
        words(GIFTS_DONATIONS, "donation", "charity", "temple", "mandir", "church", "masjid", "gurudwara", "devasthanam")
        words(FEES_CHARGES, "annual fee", "late fee", "penalty", "convenience fee", "processing fee")
        words(SUBSCRIPTIONS, "subscription", "membership")
    }
}
