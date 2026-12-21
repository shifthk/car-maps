package com.carmaps;

import org.junit.Test;
import org.junit.Rule;
import org.junit.rules.TemporaryFolder;
import org.json.*;
import java.nio.file.*;
import static org.junit.Assert.*;

public class RegionBuilderTest {
    @Rule public TemporaryFolder temp = new TemporaryFolder();

    @Test public void importsReverseOneWayAndSkipsPrivateRoad() throws Exception {
        Path osm=temp.newFile("small.osm").toPath(), out=osm.resolveSibling("output.json");
        Files.writeString(osm,"""
            <osm version="0.6">
              <node id="1" lat="-32" lon="115"/>
              <node id="2" lat="-32" lon="115.001"/>
              <way id="11"><nd ref="1"/><nd ref="2"/>
                <tag k="highway" v="residential"/><tag k="oneway" v="-1"/>
                <tag k="name" v="Test Road"/></way>
              <way id="12"><nd ref="1"/><nd ref="2"/>
                <tag k="highway" v="residential"/><tag k="access" v="private"/></way>
            </osm>""");
        RegionBuilder.main(new String[]{osm.toString(),out.toString()});
        JSONObject pack=new JSONObject(Files.readString(out));
        assertEquals(1,pack.getJSONArray("roads").length());
        JSONArray edge=pack.getJSONArray("roads").getJSONArray(0);
        assertTrue(edge.getBoolean(4));
        assertEquals(115.001,pack.getJSONArray("nodes").getJSONArray(edge.getInt(0)).getDouble(1),1e-8);
        assertThrows(FileAlreadyExistsException.class,()->RegionBuilder.main(new String[]{osm.toString(),out.toString()}));
    }
}
