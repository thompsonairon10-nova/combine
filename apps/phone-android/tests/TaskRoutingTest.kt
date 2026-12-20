package com.nova.agent

fun main() {
    val cases = mapOf(
        "Can you fix the SMS bug?" to "ORDER",
        "Can u check source" to "ORDER",
        "Can you u make NovaPhone faster" to "ORDER",
        "Execute" to "ORDER",
        "Push it to all repos" to "ORDER",
        "Merge into main" to "ORDER",
        "How long will that take?" to "STATE_ANSWER",
        "Are you connected to ADB?" to "QUESTION",
        "Can you tell me what happened?" to "QUESTION",
        "make it blue" to "BEND",
        "stop" to "STOP",
        "Can you check the progress?" to "STATE_ANSWER",
        "thanks" to "TALK"
    )
    for ((input, expected) in cases) {
        val actual = NovaAnswerStraight.concurrentSort(input).name
        check(actual == expected) { "$input gave $actual instead of $expected" }
    }
    println("Passed ${cases.size} task routing cases")
}
