package selftests.notificationtext

import com.opus.airvia.NotificationText

/** JVM self-tests for the cast notification's speaker line. */
var failures = 0

fun check(name: String, expected: String, actual: String) {
    if (expected == actual) println("PASS: $name") else {
        println("FAIL: $name — expected '$expected', got '$actual'")
        failures++
    }
}

fun main() {
    check("no sessions", "", NotificationText.speakers(emptyList()))
    check(
        "one streaming speaker", "Kitchen",
        NotificationText.speakers(listOf("Kitchen" to true)),
    )
    check(
        "lists every speaker and marks the connecting one",
        "Living Room, Kitchen (connecting…)",
        NotificationText.speakers(listOf("Living Room" to true, "Kitchen" to false)),
    )
    check(
        "lists more than three",
        "A, B, C, D",
        NotificationText.speakers(listOf("A", "B", "C", "D").map { it to true }),
    )
    if (failures > 0) error("$failures notification-text checks failed")
}
