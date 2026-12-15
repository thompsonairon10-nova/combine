---
name: skill-acquisition
description: Learn to operate unfamiliar tools from documentation and controlled experiments by building a domain-specific, testable hard skill through deliberate, systematic, sustained effort.
sources:
  - https://www.merriam-webster.com/dictionary/skill
  - https://en.wikipedia.org/wiki/Skill
---

# Skill Acquisition

## When to use

- Use when an unfamiliar tool requires a domain-specific skill — a skill used only for a certain job or task, e.g. operating a specific tool — rather than a domain-general skill such as time management, teamwork, leadership, or self-motivation.
- Use when the task requires a hard/technical skill: understanding and proficiency in a specific activity involving methods, processes, procedures, or techniques, that can be tested or quantified.
- Use when building holistic competency / life skills: critical thinking, problem-solving, resilience, and the capacity acquired through deliberate, systematic, and sustained effort to smoothly and adaptively carry out complex activities involving ideas (cognitive), things (technical), and/or people (interpersonal).
- Do not use this skill as a source for specific commands for a particular tool. [UNCERTAIN: The provided sources define "skill" but contain no tool-specific documentation, commands, or controlled-experiment procedures. Steps below extrapolate from those definitions and are marked accordingly.]

## Steps

1. Define the target result before touching the tool. A skill is the ability to act with determined results and good execution often within a given amount of time, energy, or both. Write the expected output, allowed time, and success criterion. [Source: Wikipedia definition; the writing template is an operational extrapolation — UNCERTAIN]
2. Classify the needed skill. Separate domain-general skills (time management, teamwork, leadership, self-motivation) from domain-specific skills (operating this tool for this job). Work only on the domain-specific part first. [Source: Wikipedia]
3. Inventory the tool and its documentation concretely. [UNCERTAIN — not in sources; standard PC-agent extrapolation]
   ```bash
   which <tool> || command -v <tool>; ls -l <path-to-tool>
   <tool> --help 2>&1 | head -n 200
   <tool> --version 2>&1
   ```
   Save the help output to a file before experimenting: `<tool> --help > /tmp/<tool>-help.txt 2>&1`
4. Extract the methods, processes, procedures, and techniques from the documentation. List each sub-procedure as a testable hard skill, not as a personality/soft skill. [Source: Wikipedia, Hard skills]. Note where documentation is missing, blocked, or truncated and mark those items `[UNCERTAIN]` rather than guessing.
5. Run one controlled experiment at a time. Change a single variable, use a disposable test input, and record input, command, output, time, and result. Keep experiments reversible (use a temp directory: `mkdir -p /tmp/skill-test && cd /tmp/skill-test`). [UNCERTAIN — controlled-experiment protocol is not described in the sources; it is an extrapolation of "deliberate, systematic" effort from the Life skills definition]
6. Practice deliberately, systematically, and with sustained effort. Repeat the procedure until execution is smooth and adaptive, not just once. [Source: Wikipedia, Life skills definition]
7. Assess in a realistic situation. Skill usually requires certain environmental stimuli and situations to assess the level of skill being shown and used. Test under conditions matching the real task, not only in the tutorial/example. [Source: Wikipedia]
8. Apply holistic competency during failures: use critical thinking and problem-solving, and maintain resilience and appreciation for others if collaborating. [Source: Wikipedia, Holistic competency]

## Pitfalls

- Merriam-Webster source is inaccessible in the provided material: it returned only "Just a moment... Enable JavaScript and cookies to continue." Do not cite a Merriam-Webster definition from this material. [Source limitation]
- The Wikipedia article is flagged "This article needs more citations" and includes unsourced material that "may be challenged and removed" (flag dated July 2026 in the capture). Treat its claims as provisional, not authoritative. [Source limitation]
- The provided Wikipedia capture is truncated mid-sentence in "Social skills" and does not include the "Development and maintenance / Skill building" section content. Do not claim the sources describe skill-building stages. [Source limitation]
- Do not confuse hard skills with soft skills: hard skills are easily quantifiable and may entail professional, technical, or academic qualification; soft skills are related to personality. [Source: Wikipedia]
- Do not assume a domain-general skill transfers to a domain-specific tool task. [Source: Wikipedia]
- Do not invent tool commands, flags, or documentation content. Mark any extrapolated command or procedure `[UNCERTAIN]`. [Instruction for faithful use]

## Verify

- Demonstrate the tool task end-to-end with a predetermined result and record whether it was achieved within the allotted time/energy. [Derived from Wikipedia definition of skill]
- Show quantified evidence for the hard skill: commands run, outputs produced, and errors resolved — hard skills are easily quantifiable and can be tested. [Source: Wikipedia, Hard skills]
- Re-run the task in a fresh environment/situation (new test input, clean temp directory) to confirm the skill is shown and used under realistic stimuli, not memorized for one example. [Source: Wikipedia]
- If verification fails, return to Step 4 and revise the procedure list; do not mark the skill acquired.