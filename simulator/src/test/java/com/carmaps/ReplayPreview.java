package com.carmaps;

import java.awt.*;
import java.awt.image.BufferedImage;
import java.io.File;
import javax.imageio.*;
import javax.imageio.metadata.*;
import javax.swing.*;

/** Render the real controls and route display without a desktop or real journey data. */
public final class ReplayPreview {
    public static void main(String[] args) throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            try { render(new File(args[0])); }
            catch (Exception e) { throw new IllegalStateException(e); }
        });
    }

    private static void render(File dir) throws Exception {
        dir.mkdirs();
        var panel = new JourneySimulator();
        panel.setSize(980,610);
        panel.doLayout();
        JComboBox<?> demos = null;
        JSlider position = null;
        for (Component c : panel.getComponents()) if (c instanceof JPanel row) {
            row.doLayout();
            for (Component item : row.getComponents()) {
                if (item instanceof JSlider slider) position = slider;
                if (item instanceof JComboBox<?> box && box.getItemCount() == Replay.DEMOS.length
                        && box.getItemAt(0).equals(Replay.DEMOS[0])) demos = box;
            }
        }
        var writer = ImageIO.getImageWritersByFormatName("gif").next();
        try (var stream = ImageIO.createImageOutputStream(new File(dir,"journey.gif"))) {
            writer.setOutput(stream);
            writer.prepareWriteSequence(null);
            int[][] scenes = {{0,30,55},{2,12,38},{3,52,80}};
            for (int[] scene : scenes) {
                demos.setSelectedIndex(scene[0]);
                for (int second = scene[1]; second <= scene[2]; second++) {
                    position.setValue(second);
                    var frame = new BufferedImage(980,610,BufferedImage.TYPE_INT_RGB);
                    Graphics2D graphics = frame.createGraphics();
                    graphics.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING,RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
                    panel.printAll(graphics);
                    graphics.dispose();
                    if (scene[0] == 0 && second == 33) ImageIO.write(frame,"png",new File(dir,"replay.png"));
                    var type = ImageTypeSpecifier.createFromRenderedImage(frame);
                    var meta = writer.getDefaultImageMetadata(type,writer.getDefaultWriteParam());
                    String format = meta.getNativeMetadataFormatName();
                    var root = (IIOMetadataNode) meta.getAsTree(format);
                    var control = (IIOMetadataNode) root.getElementsByTagName("GraphicControlExtension").item(0);
                    control.setAttribute("delayTime",second==scene[2] ? "85" : "20");
                    if (scene[0]==0 && second==scene[1]) {
                        var extensions = new IIOMetadataNode("ApplicationExtensions");
                        var loop = new IIOMetadataNode("ApplicationExtension");
                        loop.setAttribute("applicationID","NETSCAPE");
                        loop.setAttribute("authenticationCode","2.0");
                        loop.setUserObject(new byte[]{1,0,0});
                        extensions.appendChild(loop);
                        root.appendChild(extensions);
                    }
                    meta.setFromTree(format,root);
                    writer.writeToSequence(new IIOImage(frame,null,meta),null);
                }
            }
            writer.endWriteSequence();
        } finally { writer.dispose(); }
    }
}
