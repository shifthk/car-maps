package com.carmaps;

import java.io.UnsupportedEncodingException;
import java.net.URLDecoder;
import java.util.HashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * A destination handed over by another app, read from a map link:
 * {@code geo:lat,lng}, {@code geo:0,0?q=address}, {@code geo:0,0?q=lat,lng(Label)},
 * {@code google.navigation:q=address} or {@code google.navigation:ll=lat,lng}.
 * A {@code google.navigation:} link asks for guidance to start; a {@code geo:} link only shows the routes.
 */
final class NavLink {

    private static final Pattern COORDS =
            Pattern.compile("^\\s*(-?\\d{1,3}(?:\\.\\d+)?)\\s*,\\s*(-?\\d{1,3}(?:\\.\\d+)?)\\s*(?:\\((.*)\\))?\\s*$");

    /** Text to search for, or null when the link gives a position. */
    final String query;
    final double lat, lng;
    /** The place's name if the link gave one, else empty. */
    final String label;
    final boolean start;

    private NavLink(String query, double lat, double lng, String label, boolean start) {
        this.query = query;
        this.lat = lat;
        this.lng = lng;
        this.label = label;
        this.start = start;
    }

    boolean hasPosition() {
        return query == null;
    }

    /** @return the destination, or null if the link doesn't name one */
    static NavLink parse(String link) {
        if (link == null) return null;
        int colon = link.indexOf(':');
        if (colon < 0) return null;
        String scheme = link.substring(0, colon).toLowerCase();
        String rest = link.substring(colon + 1);
        if (rest.startsWith("//")) rest = rest.substring(2);
        boolean start;
        String path, params;
        if (scheme.equals("geo")) {
            start = false;
            int q = rest.indexOf('?');
            path = q < 0 ? rest : rest.substring(0, q);
            params = q < 0 ? "" : rest.substring(q + 1);
        } else if (scheme.equals("google.navigation")) {
            start = true;
            path = "";
            params = rest.startsWith("?") ? rest.substring(1) : rest;
        } else {
            return null;
        }
        Map<String, String> p = params(params);

        String q = p.get("q");
        if (q != null && !q.trim().isEmpty()) {
            NavLink at = coords(q, start);
            return at != null ? at : new NavLink(q.trim(), 0, 0, "", start);
        }
        NavLink at = coords(p.containsKey("ll") ? p.get("ll") : decode(path), start);
        // geo:0,0 with nothing else means "no place".
        if (at != null && (at.lat != 0 || at.lng != 0)) return at;
        return null;
    }

    private static NavLink coords(String text, boolean start) {
        if (text == null) return null;
        int semi = text.indexOf(';');   // geo:lat,lng;u=35 (uncertainty)
        if (semi >= 0) text = text.substring(0, semi);
        Matcher m = COORDS.matcher(text);
        if (!m.matches()) return null;
        double lat = Double.parseDouble(m.group(1)), lng = Double.parseDouble(m.group(2));
        if (Math.abs(lat) > 90 || Math.abs(lng) > 180) return null;
        String label = m.group(3) == null ? "" : m.group(3).trim();
        return new NavLink(null, lat, lng, label, start);
    }

    private static Map<String, String> params(String s) {
        Map<String, String> out = new HashMap<>();
        for (String pair : s.split("&")) {
            if (pair.isEmpty()) continue;
            int eq = pair.indexOf('=');
            String k = eq < 0 ? pair : pair.substring(0, eq);
            String v = eq < 0 ? "" : pair.substring(eq + 1);
            out.put(decode(k).toLowerCase(), decode(v));
        }
        return out;
    }

    private static String decode(String s) {
        try {
            return URLDecoder.decode(s, "UTF-8");
        } catch (UnsupportedEncodingException | IllegalArgumentException e) {
            return s;
        }
    }
}
