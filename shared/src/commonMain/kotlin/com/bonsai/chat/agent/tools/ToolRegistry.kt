package com.bonsai.chat.agent.tools

/**
 * The immutable map of tool name to [Tool] that every dispatch validates
 * against.
 *
 * Built once, in the composition root, and never mutated afterwards: what the
 * model may invoke is a fixed set for the lifetime of the process, so a tool
 * that appears mid-session cannot be one the user never saw in a catalogue.
 *
 * The declared properties stay data. Adding a tool later is one more entry in
 * the list this is constructed from — no branch anywhere else changes, because
 * confirmation, retry, background and verifiability rules are read from the
 * tool rather than hard-coded per name.
 *
 * Construction validates the shape of every declaration and throws
 * [IllegalArgumentException] when one is wrong: a registry that cannot be built
 * is a programming error at startup, not something a model can cause. An
 * unknown name *from the model* is the opposite case and is a repairable
 * protocol error — [find] answers null and never throws.
 */
class ToolRegistry(tools: List<Tool>) {

    private val byName: Map<String, Tool> = LinkedHashMap<String, Tool>().apply {
        tools.forEach { tool ->
            require(tool.name.matches(NAME_PATTERN)) {
                "tool name '${tool.name}' must be lower-snake-case and namespaced as domain.verb"
            }
            require(tool.description.isNotBlank()) {
                "tool '${tool.name}' must declare a one-line description for the catalogue"
            }
            require(put(tool.name, tool) == null) {
                "duplicate tool name '${tool.name}'"
            }
            val duplicateArg = tool.args.groupBy { it.name }.entries.firstOrNull { it.value.size > 1 }
            require(duplicateArg == null) {
                "tool '${tool.name}' declares argument '${duplicateArg?.key}' more than once"
            }
            tool.args.forEach { arg ->
                require(arg.name.matches(ARG_NAME_PATTERN)) {
                    "tool '${tool.name}' argument '${arg.name}' must be lower-snake-case"
                }
            }
        }
    }

    /** How many tools the registry holds. */
    val size: Int get() = byName.size

    /** Every tool name, in registration order. */
    fun names(): List<String> = byName.keys.toList()

    /** Every tool, in registration order. */
    fun all(): List<Tool> = byName.values.toList()

    /**
     * The tool called [name], or null when the registry holds no such tool.
     *
     * Null is the answer to an invented tool name from the model: it is a
     * protocol error the caller reports, never an exception and never a
     * silently substituted tool.
     */
    fun find(name: String): Tool? = byName[name]

    /** True when [name] is one this registry holds. */
    operator fun contains(name: String): Boolean = byName.containsKey(name)

    /**
     * The catalogue the model is shown, one tool per line:
     * `name(arg:type, arg:type) — description`.
     *
     * Required arguments come first, because the model reads the line left to
     * right and the arguments it must supply are the ones it must not miss. An
     * optional argument is marked with a trailing `?` on its type. A compact
     * line costs a fraction of the tokens a JSON schema costs, and the model
     * only has to recognise names it has already been shown.
     */
    fun catalogue(): String = all().joinToString("\n") { renderLine(it) }

    companion object {
        /** `domain.verb`, both halves lower-snake-case. */
        val NAME_PATTERN: Regex = Regex("^[a-z][a-z0-9_]*\\.[a-z][a-z0-9_]*$")

        /** A declared argument name: lower-snake-case, no namespace. */
        val ARG_NAME_PATTERN: Regex = Regex("^[a-z][a-z0-9_]*$")

        /** One catalogue line. */
        fun renderLine(tool: Tool): String {
            val declared = tool.args.sortedByDescending { it.required }
                .joinToString(", ") { arg ->
                    val type = arg.type.name.lowercase()
                    if (arg.required) "${arg.name}:$type" else "${arg.name}:$type?"
                }
            val hints = tool.args.filter { it.description.isNotBlank() }.joinToString("; ") {
                "${it.name}: ${it.description}"
            }
            // The hint is derived from what the tool declared, not from which
            // tool it is: the validator normalises any `*_epoch_ms` argument, so
            // the catalogue must tell the model about the same set of tools.
            val dates = if (tool.args.any { it.name.endsWith("_epoch_ms") }) {
                " Date arguments accept ISO-8601 strings (YYYY-MM-DDTHH:MM with optional UTC offset) or epoch milliseconds."
            } else ""
            return "${tool.name}($declared) — ${tool.description}$dates" +
                if (hints.isBlank()) "" else " [$hints]"
        }
    }
}
