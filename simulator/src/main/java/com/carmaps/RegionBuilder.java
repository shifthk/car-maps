package com.carmaps;

import java.io.*;
import java.nio.file.*;
import java.util.*;
import javax.xml.stream.*;
import javax.swing.*;
import org.json.*;

/** Desktop conversion of small OpenStreetMap XML extracts. Never contacts a tile server. */
public final class RegionBuilder {
    private record Node(double lat,double lon) {}
    private static final Set<String> ROADS=Set.of("motorway","trunk","primary","secondary","tertiary",
            "unclassified","residential","living_street","motorway_link","trunk_link","primary_link",
            "secondary_link","tertiary_link");
    private final Map<Long,Node> points=new HashMap<>();
    private final Map<Long,Integer> indices=new HashMap<>();
    private final Set<String> streets=new HashSet<>();
    private final JSONArray nodes=new JSONArray(), roads=new JSONArray(), places=new JSONArray();
    private final List<Long> way=new ArrayList<>();
    private final Map<String,String> tags=new HashMap<>();
    private long id;

    private int index(long ref) {
        return indices.computeIfAbsent(ref,k->{
            Node p=points.get(k);
            nodes.put(new JSONArray().put(p.lat).put(p.lon));
            return nodes.length()-1;
        });
    }

    private void processWay() throws IOException {
        String kind=tags.getOrDefault("highway","");
        if(!ROADS.contains(kind) || tags.containsKey("construction") || tags.containsKey("access:conditional")) return;
        for(String key:List.of("access","vehicle","motor_vehicle","motorcar"))
            if(!Set.of("yes","permissive","designated","public").contains(tags.getOrDefault(key,"yes")))return;
        String road=tags.getOrDefault("name",tags.getOrDefault("ref",kind.replace('_',' ')));
        String one=tags.getOrDefault("oneway",kind.equals("motorway")||"roundabout".equals(tags.get("junction"))?"yes":"no");
        if(one.equals("-1"))Collections.reverse(way);
        boolean directed=!Set.of("no","false","0").contains(one);
        boolean highway=kind.startsWith("motorway"),toll="yes".equals(tags.get("toll"));
        int speed=highway?85:kind.startsWith("primary")?50:35;
        String limit=tags.getOrDefault("maxspeed","");
        if(limit.matches("[1-9][0-9]{0,2}"))speed=Math.min(130,Integer.parseInt(limit));
        for(int j=1;j<way.size();j++){
            long a=way.get(j-1),b=way.get(j);
            if(a==b || !points.containsKey(a) || !points.containsKey(b))continue;
            int u=index(a),v=index(b);
            if(tags.containsKey("name") && streets.add(road))nodes.getJSONArray(u).put(road);
            roads.put(new JSONArray().put(u).put(v).put(road).put(speed).put(directed).put(toll).put(highway));
            if(roads.length()>180000 || nodes.length()>100000)throw new IOException("Use a smaller extract");
        }
    }

    JSONObject convert(Path file) throws Exception {
        XMLInputFactory factory=XMLInputFactory.newFactory();
        factory.setProperty(XMLInputFactory.SUPPORT_DTD,false);
        factory.setProperty(XMLInputFactory.IS_SUPPORTING_EXTERNAL_ENTITIES,false);
        try(InputStream in=Files.newInputStream(file)){
            XMLStreamReader reader=factory.createXMLStreamReader(in);
            while(reader.hasNext()){
                int event=reader.next();
                if(event==XMLStreamConstants.START_ELEMENT) {
                    switch(reader.getLocalName()) {
                        case "node" -> {
                            tags.clear();id=Long.parseLong(reader.getAttributeValue(null,"id"));
                            points.put(id,new Node(Double.parseDouble(reader.getAttributeValue(null,"lat")),
                                    Double.parseDouble(reader.getAttributeValue(null,"lon"))));
                            if(points.size()>800000)throw new IOException("Choose a smaller .osm file");
                        }
                        case "way" -> {tags.clear();way.clear();}
                        case "nd" -> way.add(Long.parseLong(reader.getAttributeValue(null,"ref")));
                        case "tag" -> tags.put(reader.getAttributeValue(null,"k"),reader.getAttributeValue(null,"v"));
                    }
                } else if(event==XMLStreamConstants.END_ELEMENT) {
                    if(reader.getLocalName().equals("way"))processWay();
                    if(reader.getLocalName().equals("node")&&tags.containsKey("name")&&places.length()<10000) {
                        Node p=points.get(id);
                        places.put(new JSONObject().put("name",tags.get("name")).put("lat",p.lat).put("lon",p.lon)
                            .put("detail",tags.getOrDefault("amenity",tags.getOrDefault("place","OSM")).replace('_',' ')));
                    }
                }
            }
            reader.close();
        }
        if(roads.length()==0)throw new IOException("No connected road segments in this extract");
        return new JSONObject().put("format",1).put("name",file.getFileName().toString())
            .put("nodes",nodes).put("roads",roads).put("places",places)
            .put("source","© OpenStreetMap contributors · ODbL");
    }

    public static void main(String[] args) throws Exception {
        boolean gui=args.length==0;
        try{
            Path source;
            if(gui){
                JFileChooser chooser=new JFileChooser();
                chooser.setDialogTitle("Choose a local .osm XML extract");
                if(chooser.showOpenDialog(null)!=JFileChooser.APPROVE_OPTION)return;
                source=chooser.getSelectedFile().toPath();
            }else source=Path.of(args[0]);
            Path out=args.length>1?Path.of(args[1]):Path.of(source+".json");
            String json=new RegionBuilder().convert(source).toString();
            if(json.getBytes(java.nio.charset.StandardCharsets.UTF_8).length>12000000)throw new IOException("Pack exceeds 12 MB. Choose a smaller area.");
            Files.writeString(out,json,StandardOpenOption.CREATE_NEW);
            if(gui)JOptionPane.showMessageDialog(null,"Created "+out+"\nImport under Advanced. Experimental routing omits turn restrictions.");
        }catch(Exception ex){
            if(gui)JOptionPane.showMessageDialog(null,ex.getMessage(),"Region build failed",JOptionPane.ERROR_MESSAGE);
            else throw ex;
        }
    }
}
