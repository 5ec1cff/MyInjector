package io.github.a13e300.myinjector.system_server

import org.junit.Assert.*
import org.junit.Test

class FreeformWindowLimitTest {
    @Test fun configUpdatesApplyToNextOperationWithoutChangingCurrentOne() {
        var configured = 4
        val policy = FreeformWindowLimit { configured }
        val stack = Any()
        assertFalse(policy.useTotalLimitForGame(stack))
        policy.withAdding(stack) {
            assertTrue(policy.useTotalLimitForGame(stack))
            assertFalse(policy.useTotalLimitForGame(Any()))
            configured = 6
            assertEquals(4, policy.limit)
        }
        assertEquals(6, policy.limit)
        assertFalse(policy.useTotalLimitForGame(stack))
        policy.withAdding(stack) { assertEquals(6, policy.limit) }
        configured = 0
        policy.withAdding(stack) {
            assertEquals(0, policy.limit)
            assertFalse(policy.useTotalLimitForGame(stack))
        }
    }

    @Test fun nestedOperationAndExceptionRestorePreviousScope() {
        var configured = 4
        val policy = FreeformWindowLimit { configured }
        val outer = Any()
        val inner = Any()
        policy.withAdding(outer) {
            configured = 8
            assertThrows(IllegalStateException::class.java) {
                policy.withAdding(inner) {
                    assertEquals(8, policy.limit)
                    assertFalse(policy.useTotalLimitForGame(outer))
                    assertTrue(policy.useTotalLimitForGame(inner))
                    error("test")
                }
            }
            assertEquals(4, policy.limit)
            assertTrue(policy.useTotalLimitForGame(outer))
            assertFalse(policy.useTotalLimitForGame(inner))
        }
        assertEquals(8, policy.limit)
        assertFalse(policy.useTotalLimitForGame(outer))
    }
}
