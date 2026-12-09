package team.sopa.boar.engine.vault

import java.time.LocalDate

/**
 * Vault.apply unlocks one boar per event since Dec 8; the rest wait in State.pending. For tests about which boars a set
 * of facts earns: apply, then keep applying the same facts until nothing is left waiting. Returns every id unlocked.
 */
fun drainApply(state: Vault.State, facts: Vault.Facts, day: LocalDate, now: Long): Pair<Vault.State, List<String>> {
    var (s, fresh) = Vault.apply(state, facts, day, now)
    val all = fresh.toMutableList()
    while (s.pending.isNotEmpty()) {
        val (next, more) = Vault.apply(s, facts, day, now)
        s = next
        all += more
    }
    return s to all
}
