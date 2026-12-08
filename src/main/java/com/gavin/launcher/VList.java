package com.gavin.launcher;

import javax.swing.*;
import java.awt.*;

import static com.gavin.launcher.Theme.*;

/** A vertical list panel that fills the scroll viewport's width (so BorderLayout.EAST stays visible). */
class VList extends JPanel implements Scrollable {
    public Dimension getPreferredScrollableViewportSize() { return getPreferredSize(); }
    public int getScrollableUnitIncrement(Rectangle v, int orient, int dir) { return 16; }
    public int getScrollableBlockIncrement(Rectangle v, int orient, int dir) { return Math.max(16, v.height - 24); }
    public boolean getScrollableTracksViewportWidth() { return true; }
    public boolean getScrollableTracksViewportHeight() { return false; }
}
