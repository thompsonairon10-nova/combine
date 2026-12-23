package com.nova.agent

/**
 * NovaSkillBoundaryFixture — permanent regression for NovaSkillCore boundary behavior.
 *
 * Preserves the 21/21 boundary checks (2026-12-21): negative/zero limits,
 * empty catalogue/job text, unmatched objectives, normal matches, and
 * Int.MAX_VALUE limit safety for matchSkills/selectSkills/matchLibrary.
 *
 * Source-only; no Android runtime, no device, no network.
 */
object NovaSkillBoundaryFixture {
    private var failures = 0

    private fun check(name: String, cond: Boolean) {
        if (cond) println("PASS $name") else {
            failures++
            println("FAIL $name")
        }
    }

    @JvmStatic
    fun main(args: Array<String>) {
        val empty = emptyList<NovaSkillCore.InstalledSkill>()
        val emptyLib = emptyList<NovaSkillCore.LibrarySkill>()

        check("matchSkills negative limit -> empty", NovaSkillCore.matchSkills("build a model", empty, -1).isEmpty())
        check("matchSkills zero limit -> empty", NovaSkillCore.matchSkills("build a model", empty, 0).isEmpty())
        check("matchLibrary negative limit -> empty", NovaSkillCore.matchLibrary("build a model", emptyLib, -1).isEmpty())
        check("matchLibrary zero limit -> empty", NovaSkillCore.matchLibrary("build a model", emptyLib, 0).isEmpty())
        check("selectSkills negative limit -> empty", NovaSkillCore.selectSkills("build a model", empty, -1).isEmpty())
        check("selectSkills zero limit -> empty", NovaSkillCore.selectSkills("build a model", empty, 0).isEmpty())

        val meta = NovaSkillCore.parseSkillMd("""
            ---
            name: demo-skill
            description: "Builds financial models and reports."
            tags: [finance, report]
            ---
            # Demo
            Do the thing.
        """.trimIndent())!!
        val one = listOf(NovaSkillCore.InstalledSkill("demo-skill", meta, "test"))
        val libOne = listOf(
            NovaSkillCore.LibrarySkill(
                "demo-skill", "demo-skill", "Builds financial models and reports.",
                "finance", "bundled", "skills/finance/demo-skill"
            )
        )

        check("matchSkills empty catalogue -> empty", NovaSkillCore.matchSkills("build a model", empty, 2).isEmpty())
        check("matchSkills empty job text -> empty", NovaSkillCore.matchSkills("", one, 2).isEmpty())
        check("matchLibrary empty catalogue -> empty", NovaSkillCore.matchLibrary("build a model", emptyLib, 2).isEmpty())
        check("matchLibrary empty job text -> empty", NovaSkillCore.matchLibrary("", libOne, 2).isEmpty())
        check("selectSkills empty catalogue -> empty", NovaSkillCore.selectSkills("build a model", empty, 2).isEmpty())
        check("selectSkills empty job text -> empty", NovaSkillCore.selectSkills("", one, 2).isEmpty())

        check("matchSkills unmatched -> empty", NovaSkillCore.matchSkills("zzzz qqqq xxxx", one, 2).isEmpty())
        check("matchLibrary unmatched -> empty", NovaSkillCore.matchLibrary("zzzz qqqq xxxx", libOne, 2).isEmpty())
        check("selectSkills unmatched -> empty", NovaSkillCore.selectSkills("zzzz qqqq xxxx", one, 2).isEmpty())

        check("matchSkills normal match", NovaSkillCore.matchSkills("build a financial model", one, 2).map { it.id } == listOf("demo-skill"))
        check("matchLibrary normal match", NovaSkillCore.matchLibrary("build a financial model", libOne, 2).map { it.name } == listOf("demo-skill"))
        check("selectSkills normal match", NovaSkillCore.selectSkills("build a financial model", one, 2).map { it.id } == listOf("demo-skill"))

        try {
            val r1 = NovaSkillCore.matchSkills("build a financial model", one, Int.MAX_VALUE)
            check("matchSkills Int.MAX_VALUE no throw", r1.size == 1)
        } catch (e: Throwable) {
            check("matchSkills Int.MAX_VALUE no throw", false)
            println("  $e")
        }
        try {
            val r2 = NovaSkillCore.matchLibrary("build a financial model", libOne, Int.MAX_VALUE)
            check("matchLibrary Int.MAX_VALUE no throw", r2.size == 1)
        } catch (e: Throwable) {
            check("matchLibrary Int.MAX_VALUE no throw", false)
            println("  $e")
        }
        try {
            val r3 = NovaSkillCore.selectSkills("build a financial model", one, Int.MAX_VALUE)
            check("selectSkills Int.MAX_VALUE no throw", r3.size == 1)
        } catch (e: Throwable) {
            check("selectSkills Int.MAX_VALUE no throw", false)
            println("  $e")
        }

        if (failures > 0) {
            println("NovaSkillBoundaryFixture: $failures FAILURES")
            kotlin.system.exitProcess(1)
        }
        println("NovaSkillBoundaryFixture: 21/21 PASS")
    }
}
