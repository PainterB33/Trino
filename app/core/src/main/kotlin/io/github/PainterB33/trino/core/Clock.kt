package io.github.PainterB33.trino.core

import java.time.Instant
import java.util.UUID

/** Injectable source of timestamps so domain logic stays testable. */
fun interface Clock {
    fun now(): Instant
}

class SystemClock : Clock {
    override fun now(): Instant = Instant.now()
}

/** Injectable id source; defaults to random UUIDs. */
fun interface IdGenerator {
    fun newId(): String
}

class UuidIdGenerator : IdGenerator {
    override fun newId(): String = UUID.randomUUID().toString()
}
