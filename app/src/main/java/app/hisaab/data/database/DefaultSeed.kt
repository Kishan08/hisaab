package app.hisaab.data.database

import app.hisaab.core.model.CategoryKind
import app.hisaab.core.model.MatchType

/** Default categories and built-in merchant rules inserted when the database is first created. */
object DefaultSeed {

    /**
     * [since] is the database version that first shipped the category. A migration inserts only the categories new
     * in that version, so a built-in category the user deleted never comes back.
     */
    data class SeedCategory(
        val id: Long,
        val name: String,
        val kind: CategoryKind,
        val icon: String,
        val color: String,
        val parentId: Long? = null,
        val since: Int = 1,
        val isInvestment: Boolean = false,
    )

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

    // Added in database v5. Ids from 1001 sit far above user categories made before v5 (those continue from 107),
    // so they can't collide; user categories made later continue above the highest of these.
    const val FRUITS = 1104L
    const val VEGETABLES = 1105L
    const val HOUSEHOLD_HELP = 1002L
    const val HOME_MAINTENANCE = 1003L
    const val INSURANCE = 1004L
    const val KIDS = 1005L
    const val PETS = 1006L
    const val FITNESS = 1007L
    const val RELIGIOUS = 1008L
    const val LAUNDRY = 1009L
    const val TAXES = 1010L
    const val INVESTMENTS = 1011L
    const val SIP = 1151L

    const val FREELANCE = 1201L
    const val BONUS = 1202L
    const val DIVIDENDS = 1203L
    const val CASHBACK = 1204L
    const val PENSION = 1205L
    const val CAPITAL_GAINS = 1206L

    /** Database version that added the newest built-in categories. */
    const val CATEGORIES_V5 = 5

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

        // --- added in v5 ---
        SeedCategory(FRUITS, "Fruits", CategoryKind.EXPENSE, "fruit", "GREEN", GROCERIES, 5),
        SeedCategory(VEGETABLES, "Vegetables", CategoryKind.EXPENSE, "vegetable", "GREEN", GROCERIES, 5),
        SeedCategory(1101, "Dairy & milk", CategoryKind.EXPENSE, "local_drink", "GREEN", GROCERIES, 5),
        SeedCategory(1102, "Staples & kirana", CategoryKind.EXPENSE, "kitchen", "GREEN", GROCERIES, 5),
        SeedCategory(1103, "Snacks & beverages", CategoryKind.EXPENSE, "cookie", "GREEN", GROCERIES, 5),
        SeedCategory(1111, "Tea, coffee & snacks", CategoryKind.EXPENSE, "local_cafe", "ORANGE", FOOD, 5),
        SeedCategory(1112, "Food delivery", CategoryKind.EXPENSE, "delivery_dining", "ORANGE", FOOD, 5),
        SeedCategory(1113, "Sweets & bakery", CategoryKind.EXPENSE, "bakery_dining", "ORANGE", FOOD, 5),
        SeedCategory(1121, "Electricity", CategoryKind.EXPENSE, "electric_bolt", "TEAL", BILLS, 5),
        SeedCategory(1122, "Water", CategoryKind.EXPENSE, "water_drop", "TEAL", BILLS, 5),
        SeedCategory(1123, "Gas & LPG", CategoryKind.EXPENSE, "propane_tank", "TEAL", BILLS, 5),
        SeedCategory(1124, "Mobile & internet", CategoryKind.EXPENSE, "wifi", "TEAL", BILLS, 5),
        SeedCategory(1125, "DTH & OTT", CategoryKind.EXPENSE, "tv", "TEAL", BILLS, 5),
        SeedCategory(1131, "Parking & tolls", CategoryKind.EXPENSE, "local_parking", "BLUE", TRANSPORT, 5),
        SeedCategory(1132, "Vehicle service", CategoryKind.EXPENSE, "car_repair", "BLUE", TRANSPORT, 5),
        SeedCategory(1133, "Metro, bus & cab", CategoryKind.EXPENSE, "directions_bus", "BLUE", TRANSPORT, 5),
        SeedCategory(1141, "Clothing", CategoryKind.EXPENSE, "checkroom", "PINK", SHOPPING, 5),
        SeedCategory(1142, "Electronics", CategoryKind.EXPENSE, "devices", "PINK", SHOPPING, 5),
        SeedCategory(1143, "Home & kitchen", CategoryKind.EXPENSE, "kitchen", "PINK", SHOPPING, 5),
        SeedCategory(HOUSEHOLD_HELP, "Household help", CategoryKind.EXPENSE, "cleaning_services", "TEAL", since = 5),
        SeedCategory(HOME_MAINTENANCE, "Home maintenance", CategoryKind.EXPENSE, "handyman", "SLATE", since = 5),
        SeedCategory(INSURANCE, "Insurance", CategoryKind.EXPENSE, "health_and_safety", "BLUE", since = 5),
        SeedCategory(KIDS, "Kids & childcare", CategoryKind.EXPENSE, "child_care", "PINK", since = 5),
        SeedCategory(PETS, "Pets", CategoryKind.EXPENSE, "pets", "ORANGE", since = 5),
        SeedCategory(FITNESS, "Fitness & sports", CategoryKind.EXPENSE, "fitness_center", "RED", since = 5),
        SeedCategory(RELIGIOUS, "Religious & pooja", CategoryKind.EXPENSE, "temple_hindu", "YELLOW", since = 5),
        SeedCategory(LAUNDRY, "Laundry", CategoryKind.EXPENSE, "local_laundry_service", "BLUE", since = 5),
        SeedCategory(TAXES, "Taxes", CategoryKind.EXPENSE, "gavel", "SLATE", since = 5),
        SeedCategory(INVESTMENTS, "Investments", CategoryKind.EXPENSE, "show_chart", "GREEN", since = 5, isInvestment = true),
        SeedCategory(SIP, "SIP & mutual funds", CategoryKind.EXPENSE, "trending_up", "GREEN", INVESTMENTS, 5),
        SeedCategory(1152, "Stocks", CategoryKind.EXPENSE, "candlestick_chart", "GREEN", INVESTMENTS, 5),
        SeedCategory(1153, "PPF, EPF & NPS", CategoryKind.EXPENSE, "account_balance_wallet", "GREEN", INVESTMENTS, 5),
        SeedCategory(1154, "Fixed & recurring deposits", CategoryKind.EXPENSE, "savings", "GREEN", INVESTMENTS, 5),
        SeedCategory(1155, "Gold", CategoryKind.EXPENSE, "diamond", "GREEN", INVESTMENTS, 5),

        SeedCategory(FREELANCE, "Freelance", CategoryKind.INCOME, "laptop", "TEAL", since = 5),
        SeedCategory(BONUS, "Bonus", CategoryKind.INCOME, "celebration", "GREEN", since = 5),
        SeedCategory(DIVIDENDS, "Dividends", CategoryKind.INCOME, "pie_chart", "BLUE", since = 5),
        SeedCategory(CASHBACK, "Cashback & rewards", CategoryKind.INCOME, "card_giftcard", "PINK", since = 5),
        SeedCategory(PENSION, "Pension", CategoryKind.INCOME, "elderly", "VIOLET", since = 5),
        SeedCategory(CAPITAL_GAINS, "Capital gains", CategoryKind.INCOME, "candlestick_chart", "GREEN", since = 5),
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
    const val RULES_VERSION = 3

    /** Built-in shop words that pointed at Groceries before v5 and at its Fruits / Vegetables subcategories from v5. */
    val FRUIT_WORDS = arrayOf("fruits")
    val VEGETABLE_WORDS = arrayOf("vegetables", "vegetable", "sabzi")

    /**
     * The built-in rules as database v2–v4 shipped them: no v5 rules, fruit and vegetable words still on Groceries.
     * The v1→2 migration inserts these, so a v1 install moving straight to v5 ends up like every other install.
     */
    fun rulesBeforeV5(): List<SeedRule> = (rules - rulesV5.toSet())
        .map { if (it.categoryId == FRUITS || it.categoryId == VEGETABLES) it.copy(categoryId = GROCERIES) else it }

    /** Rules first shipped in database v5 (RULES_VERSION 3); the v5 migration inserts only these. */
    val rulesV5: List<SeedRule> = buildList {
        brands(SIP, "groww", "kuvera", "paytm money", "et money", "kfintech", "bse star mf", "mutual fund")
        brands(INVESTMENTS, "zerodha", "upstox", "angel one", "icici direct", "hdfc securities")
        brands(INSURANCE, "policybazaar", "acko", "digit insurance", "star health", "hdfc ergo", "icici lombard",
            "bajaj allianz", "max life", "tata aia", "niva bupa", "care health", "sbi life")
        brands(GROCERIES, "kisankonnect", "otipy")
        brands(PETS, "supertails", "heads up for tails")
        words(LAUNDRY, "laundry", "dry clean", "dry cleaners")
        words(TAXES, "income tax", "advance tax", "property tax")
    }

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
            "mart", "grocery", "groceries", "dairy", "milk", "meat", "chicken",
            "mutton", "departmental store")
        // Moved from Groceries to its Fruits and Vegetables subcategories in v5 (the migration re-files these rules).
        words(FRUITS, *FRUIT_WORDS)
        words(VEGETABLES, *VEGETABLE_WORDS)
        addAll(rulesV5)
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
