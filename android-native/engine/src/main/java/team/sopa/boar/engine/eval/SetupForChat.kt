package team.sopa.boar.engine.eval

import team.sopa.boar.engine.EngineTweaks

/**
 * "Use this setup in chat" (wizard step 5, BOAR-82): a run made with a Custom engine setup offers it to the chat.
 * Auto runs ([run] null) and runs whose setup the chat already has offer nothing.
 */
object SetupForChat {
    fun offer(run: EngineTweaks?, chat: EngineTweaks): EngineTweaks? = run?.takeIf { it != chat }
}
