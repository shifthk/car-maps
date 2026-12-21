package dev.claudedrive

import org.junit.Assert.*
import org.junit.Test

class TripCommandsTest {
    @Test fun recognisesOnlyExplicitCommands() {
        assertEquals("home", TripCommands.parse("Take me home the quickest way."))
        assertEquals("compare", TripCommands.parse("Is my usual way faster?"))
        assertEquals("pause", TripCommands.parse("Pause music"))
        assertEquals("food", TripCommands.parse("I’m hungry!"))
        assertEquals("charger", TripCommands.parse("Find a charger on the way"))
        assertEquals("park", TripCommands.parse("Remember where I parked"))
        assertNull(TripCommands.parse("Don't stop navigation."))
        assertNull(TripCommands.parse("What happens if I say take me home?"))
    }
}
