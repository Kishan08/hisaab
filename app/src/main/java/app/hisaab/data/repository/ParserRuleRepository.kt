package app.hisaab.data.repository

import app.hisaab.core.model.TxnType
import app.hisaab.data.database.HisaabDatabase
import app.hisaab.data.database.entity.ParserRuleEntity
import app.hisaab.parser.CustomRule
import app.hisaab.parser.Direction
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import java.time.Clock
import javax.inject.Inject
import javax.inject.Singleton

/** A user-made SMS template. [moneyIn] = credit; otherwise a debit. */
data class ParserRule(
    val id: Long = 0,
    val name: String,
    val senderRegex: String,
    val bodyRegex: String,
    val moneyIn: Boolean,
    val enabled: Boolean = true,
) {
    fun toCustomRule() = CustomRule(id, name, senderRegex, bodyRegex, if (moneyIn) Direction.CREDIT else Direction.DEBIT)
}

@Singleton
class ParserRuleRepository @Inject constructor(private val db: HisaabDatabase, private val clock: Clock) {
    private val dao = db.parserRuleDao()

    fun observeAll(): Flow<List<ParserRule>> = dao.observeAll().map { list -> list.map { it.toModel() } }
    suspend fun get(id: Long) = dao.getById(id)?.toModel()
    suspend fun enabledRules(): List<CustomRule> = dao.getEnabled().map { it.toModel().toCustomRule() }

    /** Throws IllegalArgumentException with a user-facing message when the rule can't work. */
    suspend fun save(rule: ParserRule): Long {
        require(rule.name.isNotBlank()) { "Give the rule a name" }
        rule.toCustomRule().problem()?.let { throw IllegalArgumentException(it) }
        val existing = if (rule.id != 0L) dao.getById(rule.id) else null
        val entity = ParserRuleEntity(
            id = existing?.id ?: 0,
            name = rule.name.trim(),
            senderRegex = rule.senderRegex.trim(),
            bodyRegex = rule.bodyRegex.trim(),
            fieldMapJson = "{}", // fields come from named groups in the body pattern
            txnTypeHint = if (rule.moneyIn) TxnType.INCOME else TxnType.EXPENSE,
            enabled = rule.enabled,
            createdAt = existing?.createdAt ?: clock.millis(),
        )
        return if (existing == null) dao.insert(entity) else entity.id.also { dao.update(entity) }
    }

    suspend fun delete(id: Long) {
        dao.delete(id)
    }

    private fun ParserRuleEntity.toModel() = ParserRule(id, name, senderRegex, bodyRegex, moneyIn = txnTypeHint == TxnType.INCOME, enabled = enabled)
}
