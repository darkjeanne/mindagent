package mindagent.ui;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Extracts tile coordinate references {@code (x, y)} from assistant messages and
 * provides safe Arc markup escaping. Pure Java (no Scene2D dependency).
 */
public final class CoordLinkParser{
    public static final int MAX_COORDS_PER_MESSAGE = 12;
    private static final Pattern COORD_PATTERN = Pattern.compile("(?<![0-9a-zA-Z_-])\\(\\s*(\\d{1,4})\\s*,\\s*(\\d{1,4})\\s*\\)");

    public static final class TileCoord{
        private final int x;
        private final int y;

        public TileCoord(int x, int y){
            this.x = x;
            this.y = y;
        }

        public int x(){ return x; }
        public int y(){ return y; }

        @Override
        public boolean equals(Object o){
            if(this == o) return true;
            if(!(o instanceof TileCoord other)) return false;
            return x == other.x && y == other.y;
        }

        @Override
        public int hashCode(){
            return Objects.hash(x, y);
        }

        @Override
        public String toString(){
            return "(" + x + ", " + y + ")";
        }
    }

    private CoordLinkParser(){}

    public static List<TileCoord> parse(String text){
        if(text == null || text.isEmpty()) return Collections.emptyList();
        Set<TileCoord> unique = new LinkedHashSet<>();
        Matcher m = COORD_PATTERN.matcher(text);
        while(m.find() && unique.size() < MAX_COORDS_PER_MESSAGE){
            int x = Integer.parseInt(m.group(1));
            int y = Integer.parseInt(m.group(2));
            unique.add(new TileCoord(x, y));
        }
        return new ArrayList<>(unique);
    }

    /** Escapes '[' so arbitrary text never triggers Arc color markup. */
    public static String escapeMarkup(String raw){
        if(raw == null || raw.isEmpty()) return "";
        return raw.replace("[", "[[");
    }
}
