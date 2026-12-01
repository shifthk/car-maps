package com.carmaps;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class NavLinkTest {

    @Test
    public void addressSearches() {
        NavLink l = NavLink.parse("geo:0,0?q=12%20Smith%20St%2C%20Ryde%20NSW");
        assertEquals("12 Smith St, Ryde NSW", l.query);
        assertFalse(l.start);

        l = NavLink.parse("google.navigation:q=Bunnings+Rydalmere");
        assertEquals("Bunnings Rydalmere", l.query);
        assertTrue(l.start);
    }

    @Test
    public void positions() {
        NavLink l = NavLink.parse("geo:-33.8688,151.2093");
        assertTrue(l.hasPosition());
        assertEquals(-33.8688, l.lat, 1e-9);
        assertEquals(151.2093, l.lng, 1e-9);

        l = NavLink.parse("geo:0,0?q=-33.86,151.21(Sydney%20Opera%20House)");
        assertTrue(l.hasPosition());
        assertEquals("Sydney Opera House", l.label);

        l = NavLink.parse("google.navigation:ll=-33.8,151.2&mode=d");
        assertTrue(l.hasPosition() && l.start);

        l = NavLink.parse("geo:-33.8,151.2;u=35");
        assertEquals(151.2, l.lng, 1e-9);
    }

    @Test
    public void nothingToGoTo() {
        assertNull(NavLink.parse("geo:0,0"));
        assertNull(NavLink.parse("geo:0,0?q="));
        assertNull(NavLink.parse("https://example.com"));
        assertNull(NavLink.parse(null));
    }
}
