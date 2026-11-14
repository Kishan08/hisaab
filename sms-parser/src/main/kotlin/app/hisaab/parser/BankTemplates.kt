package app.hisaab.parser

/**
 * A regex for one known message layout. Named groups: amount (required), account, merchant, ref, date.
 * Bodies are whitespace-normalised (single spaces) before matching, so patterns use plain spaces.
 */
class TemplatePattern(
    val id: String,
    pattern: String,
    val direction: Direction,
    val accountKind: AccountKind? = null,
) {
    val regex = Regex(pattern, RegexOption.IGNORE_CASE)

    /** The layout itself says how the money moved, even when the message never says "UPI". */
    val channel: Channel? = when {
        ".upi" in id -> Channel.UPI
        ".card" in id -> Channel.CARD
        else -> null
    }
}

class BankTemplate(val bank: Bank, val patterns: List<TemplatePattern>)

/** Layouts written from publicly documented alert formats. Anything else falls back to the generic extractor. */
object BankTemplates {
    private const val AMT = """(?<amount>[0-9][0-9,]*(?:\.[0-9]+)?)"""
    private const val ACC = """[\dx*]*?(?<account>\d{3,4})"""
    private const val RS = """(?:rs\.?|inr|₹) ?"""

    val all: List<BankTemplate> = listOf(
        BankTemplate(
            Bank.HDFC,
            listOf(
                TemplatePattern("hdfc.upi_sent", """sent $RS$AMT from hdfc bank a/c $ACC to (?<merchant>.+?) on (?<date>[\d/-]+) ref (?<ref>\d+)""", Direction.DEBIT),
                TemplatePattern("hdfc.card_spent", """spent $RS$AMT from hdfc bank card $ACC at (?<merchant>.+?) on (?<date>[\d/:-]+)""", Direction.DEBIT, AccountKind.CREDIT_CARD),
                TemplatePattern(
                    "hdfc.upi_credit",
                    """$RS$AMT credited to hdfc bank a/c $ACC on (?<date>[\d/-]+) by a/c linked to vpa (?<merchant>\S+) \(upi ref no\.? (?<ref>\d+)\)""",
                    Direction.CREDIT,
                ),
                TemplatePattern("hdfc.deposit", """$RS$AMT deposited in hdfc bank a/c $ACC on (?<date>[\w-]+) for (?<merchant>.+?)\. avl bal""", Direction.CREDIT),
            ),
        ),
        BankTemplate(
            Bank.SBI,
            listOf(
                TemplatePattern("sbi.upi_debit", """a/c $ACC debited by $AMT on date (?<date>\w+) trf to (?<merchant>.+?) refno (?<ref>\d+)""", Direction.DEBIT),
                TemplatePattern("sbi.upi_credit", """a/c ?$ACC credited by $RS$AMT on (?<date>\w+) by (?:(?<merchant>[^(]+?) )?\(?ref no (?<ref>\d+)""", Direction.CREDIT),
                TemplatePattern("sbi.card_spent", """$RS$AMT spent on your sbi credit card ending (?<account>\d{4}) at (?<merchant>.+?) on (?<date>[\d/-]+)""", Direction.DEBIT, AccountKind.CREDIT_CARD),
            ),
        ),
        BankTemplate(
            Bank.ICICI,
            listOf(
                TemplatePattern("icici.upi_debit", """acct $ACC debited for $RS$AMT on (?<date>[\w-]+); (?<merchant>.+?) credited\. upi:(?<ref>\d+)""", Direction.DEBIT),
                TemplatePattern("icici.card_spent", """$RS$AMT spent using icici bank card $ACC on (?<date>[\w-]+) on (?<merchant>.+?)\. avl""", Direction.DEBIT, AccountKind.CREDIT_CARD),
                TemplatePattern("icici.upi_credit", """acct $ACC is credited with $RS$AMT on (?<date>[\w-]+) from (?<merchant>.+?)\. upi:(?<ref>\d+)""", Direction.CREDIT),
            ),
        ),
        BankTemplate(
            Bank.AXIS,
            listOf(
                TemplatePattern("axis.upi_debit", """$RS$AMT debited a/c no\. $ACC (?<date>[\d-]+, [\d:]+) upi/p2[am]/(?<ref>\d+)/(?<merchant>[^/]+?)(?: not you| avl|$)""", Direction.DEBIT),
                TemplatePattern("axis.upi_credit", """$RS$AMT credited a/c no\. $ACC (?<date>[\d-]+, [\d:]+)(?: ist)? upi/p2[am]/(?<ref>\d+)/(?<merchant>[^/]+?)(?: not you| avl|$)""", Direction.CREDIT),
                TemplatePattern("axis.card_spent", """spent card no\. $ACC $RS$AMT (?<date>[\d-]+ [\d:]+) (?<merchant>.+?) avl lmt""", Direction.DEBIT, AccountKind.CREDIT_CARD),
            ),
        ),
        BankTemplate(
            Bank.KOTAK,
            listOf(
                TemplatePattern("kotak.upi_sent", """sent $RS$AMT from kotak bank ac $ACC to (?<merchant>\S+) on (?<date>[\d/-]+)\. ?upi ref:? ?(?<ref>\d+)""", Direction.DEBIT),
                TemplatePattern("kotak.upi_received", """received $RS$AMT in your kotak bank ac $ACC from (?<merchant>\S+) on (?<date>[\d/-]+)\. ?upi ref:? ?(?<ref>\d+)""", Direction.CREDIT),
            ),
        ),
        BankTemplate(
            Bank.IDFC,
            listOf(
                TemplatePattern("idfc.debit", """a/c $ACC is debited by $RS$AMT on (?<date>[\d/-]+(?: [\d:]+)?)""", Direction.DEBIT),
                TemplatePattern("idfc.credit", """a/c $ACC is credited by $RS$AMT on (?<date>[\d/-]+(?: [\d:]+)?)""", Direction.CREDIT),
            ),
        ),
        BankTemplate(
            Bank.BOB,
            listOf(
                TemplatePattern("bob.upi_debit", """$RS$AMT dr\. from a/c $ACC and cr\. to (?<merchant>\S+?)\. ref:(?<ref>\d+)""", Direction.DEBIT),
                TemplatePattern("bob.upi_credit", """$RS$AMT cr\. to a/c $ACC from (?<merchant>\S+?)\. ref:(?<ref>\d+)""", Direction.CREDIT),
            ),
        ),
        BankTemplate(
            Bank.PNB,
            listOf(
                TemplatePattern("pnb.upi_debit", """a/c $ACC debited $RS$AMT dt (?<date>[\d-]+ [\d:]+) thru upi:(?<ref>\d+)""", Direction.DEBIT),
                TemplatePattern("pnb.upi_credit", """a/c $ACC credited $RS$AMT dt (?<date>[\d-]+ [\d:]+) thru upi:(?<ref>\d+)""", Direction.CREDIT),
            ),
        ),
        BankTemplate(
            Bank.YES,
            listOf(
                TemplatePattern("yes.upi_debit", """$RS$AMT debited from a/c $ACC on (?<date>[\w-]+) for upi-(?<ref>\d+)-(?<merchant>[^.]+)""", Direction.DEBIT),
            ),
        ),
        BankTemplate(
            Bank.INDUSIND,
            listOf(
                TemplatePattern("indusind.upi_debit", """a/c $ACC is debited by $RS$AMT towards upi/(?<ref>\d+)/(?<merchant>[^.]+)""", Direction.DEBIT),
            ),
        ),
        BankTemplate(
            Bank.PAYTM,
            listOf(
                TemplatePattern("paytm.paid", """paid $RS$AMT to (?<merchant>.+?) from paytm payments bank a/c $ACC\. upi ref:? ?(?<ref>\d+)""", Direction.DEBIT),
                TemplatePattern("paytm.received", """received $RS$AMT from (?<merchant>.+?) in your paytm payments bank a/c $ACC\. upi ref:? ?(?<ref>\d+)""", Direction.CREDIT),
            ),
        ),
    )

    val byBank: Map<Bank, BankTemplate> = all.associateBy { it.bank }
}
