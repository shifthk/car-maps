package com.carmaps;

import javax.swing.*;
import javax.swing.border.EmptyBorder;
import java.awt.*;
import java.awt.geom.Path2D;
import java.io.IOException;
import java.util.Locale;

public final class JourneySimulator extends JPanel {
    private static final Color BG = new Color(0x0c1825), PANEL = new Color(0x13283b),
            MINT = new Color(0x57e3c2), MUTED = new Color(0x9eb5c7), GOLD = new Color(0xffc468);
    private Replay trip = Replay.demo(0);
    private final JSlider position = new JSlider(0, trip.frames.size()-1, 0);
    private final JLabel clock = new JLabel();
    private final JButton play = new JButton("Play");
    private final Timer timer = new Timer(250, e -> {
        position.setValue(position.getValue()+1);
        if (position.getValue() == position.getMaximum()) pause();
    });

    JourneySimulator() {
        super(new BorderLayout(12,12));
        setBackground(BG);
        setBorder(new EmptyBorder(20,24,20,24));
        setPreferredSize(new Dimension(980,610));
        JPanel top = row();
        JLabel brand = new JLabel("CAR MAPS    /    Journey simulator     5.0");
        brand.setFont(new Font("SansSerif", Font.BOLD, 18));
        brand.setForeground(Color.WHITE);
        top.add(brand);
        top.add(Box.createHorizontalGlue());
        JComboBox<String> demos = new JComboBox<>(Replay.DEMOS);
        demos.setMaximumSize(new Dimension(190,32));
        demos.addActionListener(e -> {
            if (demos.getSelectedIndex() >= 0) load(Replay.demo(demos.getSelectedIndex()));
        });
        top.add(demos);
        JButton open = new JButton("Open CSV…");
        open.addActionListener(e -> {
            pause();
            JFileChooser chooser = new JFileChooser();
            if (chooser.showOpenDialog(this) != JFileChooser.APPROVE_OPTION) return;
            try {
                load(Replay.read(chooser.getSelectedFile().toPath()));
                demos.setSelectedIndex(-1);
                brand.setText("CAR MAPS    /    " + chooser.getSelectedFile().getName());
            } catch (IOException ex) {
                JOptionPane.showMessageDialog(this, ex.getMessage(), "Cannot open trip", JOptionPane.ERROR_MESSAGE);
            }
        });
        demos.addActionListener(e -> {
            if (demos.getSelectedIndex() >= 0) brand.setText("CAR MAPS    /    Journey simulator     5.0");
        });
        top.add(Box.createHorizontalStrut(10));
        top.add(open);
        add(top, BorderLayout.NORTH);
        add(new Display(), BorderLayout.CENTER);
        JPanel bottom = row();
        play.addActionListener(e -> {
            if (timer.isRunning()) { pause(); return; }
            if (position.getValue() == position.getMaximum()) position.setValue(0);
            play.setText("Pause");
            timer.start();
        });
        JButton reset = new JButton("Reset");
        reset.addActionListener(e -> { pause(); position.setValue(0); });
        JComboBox<String> speed = new JComboBox<>(new String[]{"1×","2×","4×","8×","16×"});
        speed.setSelectedIndex(2);
        speed.setMaximumSize(new Dimension(78,32));
        speed.addActionListener(e -> {
            timer.setDelay(1000 >> speed.getSelectedIndex());
            timer.setInitialDelay(timer.getDelay());
        });
        position.setOpaque(false);
        position.addChangeListener(e -> { updateClock(); repaint(); });
        clock.setForeground(Color.WHITE);
        clock.setFont(new Font("Monospaced", Font.PLAIN, 14));
        updateClock();
        for (JComponent c : new JComponent[]{play, reset, position, clock, speed}) {
            bottom.add(c);
            bottom.add(Box.createHorizontalStrut(8));
        }
        add(bottom, BorderLayout.SOUTH);
    }

    private static JPanel row() {
        JPanel panel = new JPanel();
        panel.setLayout(new BoxLayout(panel, BoxLayout.X_AXIS));
        panel.setOpaque(false);
        return panel;
    }

    private void updateClock() {
        clock.setText(time(position.getValue()) + " / " + time(position.getMaximum()));
    }

    private static String time(int s) { return String.format(Locale.ROOT, "%02d:%02d", s/60, s%60); }

    private void pause() { timer.stop(); play.setText("Play"); }

    private void load(Replay next) {
        pause();
        trip = next;
        position.setValue(0);
        position.setMaximum(trip.frames.size()-1);
        repaint();
    }

    private final class Display extends JPanel {
        private double minX, minY, scale, cos, ox, oy;
        private int x(Replay.Point p) { return (int)(ox + (p.lon()-minX)*cos*scale); }
        private int y(Replay.Point p) { return (int)(oy - (p.lat()-minY)*scale); }

        private void label(Graphics2D g, String text, int x, int y, int size, Color color) {
            g.setFont(new Font("SansSerif", size >= 18 ? Font.BOLD : Font.PLAIN, size));
            g.setColor(color);
            g.drawString(text, x, y);
        }

        @Override protected void paintComponent(Graphics graphics) {
            Graphics2D g = (Graphics2D) graphics.create();
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            int w = getWidth(), h = getHeight(), map = w - 302;
            g.setColor(BG);
            g.fillRect(0,0,w,h);
            g.setColor(PANEL);
            g.fillRoundRect(0,0,map,h,24,24);
            g.fillRoundRect(map+14,0,288,h,24,24);
            var frame = trip.frames.get(position.getValue());
            var p = frame.progress();
            var fix = frame.fix();
            var state = frame.state();
            var first = trip.road.get(0);
            double right = minX = first.lon(), top = minY = first.lat();
            for (var a : trip.road) {
                minX = Math.min(minX,a.lon()); right = Math.max(right,a.lon());
                minY = Math.min(minY,a.lat()); top = Math.max(top,a.lat());
            }
            for (var f : trip.fixes) {
                var a = f.point();
                minX = Math.min(minX,a.lon()); right = Math.max(right,a.lon());
                minY = Math.min(minY,a.lat()); top = Math.max(top,a.lat());
            }
            cos = Math.cos(Math.toRadians(first.lat()));
            scale = Math.min((map-100)/Math.max(1e-7,(right-minX)*cos),(h-170)/Math.max(1e-7,top-minY));
            ox = (map-(right-minX)*cos*scale)/2;
            oy = (h+(top-minY)*scale)/2;
            g.setColor(new Color(0x1c354a));
            for (int i=25;i<map-20;i+=36) g.drawLine(i,60,i,h-68);
            for (int i=60;i<h-68;i+=36) g.drawLine(24,i,map-24,i);
            label(g,"ROUTE  /  GPS REPLAY",24,34,14,MUTED);
            Path2D path = new Path2D.Double();
            path.moveTo(x(first),y(first));
            for (var a : trip.road) path.lineTo(x(a),y(a));
            g.setStroke(new BasicStroke(8,BasicStroke.CAP_ROUND,BasicStroke.JOIN_ROUND));
            g.setColor(new Color(0x5682ae));
            g.draw(path);
            var end = trip.road.get(trip.road.size()-1);
            g.setColor(Color.WHITE);
            g.fillRect(x(end)-6,y(end)-6,12,12);
            g.setColor(GOLD);
            for (var f : trip.fixes) {
                if (f.second()>frame.second()) break;
                g.fillOval(x(f.point())-2,y(f.point())-2,4,4);
            }
            if (p != null && !p.offRoute) {
                var snap = new Replay.Point(p.snapLat,p.snapLng);
                g.setColor(MINT);
                g.fillOval(x(snap)-12,y(snap)-12,24,24);
            }
            if (fix != null && p != null) {
                g.setColor(GOLD);
                g.fillOval(x(fix.point())-6,y(fix.point())-6,12,12);
            }
            label(g,"●  GPS",24,h-40,14,GOLD);
            label(g,"●  Matched",106,h-40,14,MINT);
            label(g,"■  Destination",220,h-40,14,Color.WHITE);
            int left = map+35;
            boolean tracking = state == Guidance.State.TRACKING;
            label(g,"GUIDANCE",left,34,14,MUTED);
            boolean estimating = frame.estimate() >= 0;
            String turn = estimating ? "~" + Geo.distance(frame.estimate()) : tracking ? Geo.distance(p.distToManeuver) : state.title;
            label(g,turn,left,83,24,tracking && !estimating ? MINT : GOLD);
            g.clipRect(left,90,244,38);
            label(g,estimating ? "GPS weak · estimate" : tracking ? p.text : state.detail,left,111,16,Color.WHITE);
            g.setClip(null);
            if (tracking && !estimating && !p.following.isEmpty()) label(g,"Then " + p.following,left,132,13,MINT);
            String[] names = {"Route remaining","Distance from route","GPS accuracy","Age of last fix"};
            String[] values = {p == null || p.offRoute ? "—" : Geo.distance(p.remainDist),
                    p == null ? "—" : Math.round(p.offBy)+" m",
                    fix == null ? "—" : "±"+Math.round(fix.accuracy())+" m",
                    fix == null ? "—" : (frame.second()-fix.second())+" s"};
            for (int i=0;i<4;i++) {
                int y = 155+i*(h-205)/4;
                label(g,names[i],left,y,14,MUTED);
                label(g,values[i],left,y+27,21,Color.WHITE);
            }
            for (var f : trip.frames) {
                g.setColor(switch(f.state()) {
                    case TRACKING, ARRIVED -> MINT;
                    case LOST, RETRY -> new Color(0xff807c);
                    default -> GOLD;
                });
                int tx = 24+f.second()*(w-48)/trip.frames.size();
                g.fillRect(tx,h-18,1+(w-48)/trip.frames.size(),4);
            }
            g.setColor(Color.WHITE);
            int marker = 24 + frame.second()*(w-48)/trip.frames.size();
            g.fillRect(marker-1,h-23,3,14);
            g.dispose();
        }
    }

    public static void main(String[] args) {
        SwingUtilities.invokeLater(() -> {
            JFrame window = new JFrame("Car Maps 5.0 preview  •  Journey simulator");
            window.setDefaultCloseOperation(JFrame.EXIT_ON_CLOSE);
            window.setContentPane(new JourneySimulator());
            window.pack();
            window.setMinimumSize(new Dimension(850,560));
            window.setLocationRelativeTo(null);
            window.setVisible(true);
        });
    }
}
