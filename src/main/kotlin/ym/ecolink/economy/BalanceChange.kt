package ym.ecolink.economy

import java.math.BigDecimal

/** A committed balance and the actual signed amount applied by that transaction. */
data class BalanceChange(val record: AccountRecord, val delta: BigDecimal)
