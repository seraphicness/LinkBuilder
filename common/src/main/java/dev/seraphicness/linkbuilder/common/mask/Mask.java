package dev.seraphicness.linkbuilder.common.mask;

import dev.seraphicness.linkbuilder.common.i18n.Tr;
import dev.seraphicness.linkbuilder.common.expr.Expression;
import dev.seraphicness.linkbuilder.common.pattern.BlockMask;
import dev.seraphicness.linkbuilder.common.state.BlockStateString;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Composable block condition, parsed from text.
 *
 * <pre>
 *  stone,dirt                block list (properties optional: oak_stairs[half=top])
 *  !expr   a &amp; b   a | b   (expr)
 *  #air #solid #surface #sky #sel #region #existing
 *  ##logs                    blocks in a tag (WorldEdit)
 *  ^[waterlogged=true]       blocks with these property values; blocks without the property pass
 *  ^=[waterlogged=true]      the same, but blocks without the property fail
 *  biome(plains,desert)
 *  above(mask) below(mask) adjacent(mask) neighbor(mask)   (adjacent = any of 6, neighbor = any of 26)
 *  near(radius, mask)        any block within radius matches
 *  offset(dx,dy,dz, mask)    test another position
 *  angle(min,max)            surface slope in degrees (0 flat, 90 vertical)
 *  y(min,max)                height range
 *  &gt;mask &lt;mask              WorldEdit: the block on top of / underneath a match
 *  %50                       random share of positions
 *  $plains                   biome (WorldEdit)
 *  =expression               WorldEdit expression over x, y, z; must come last
 *  src(mask) dst(mask)       source (clipboard) / destination block during pastes
 * </pre>
 */
public sealed interface Mask {

    boolean test(MaskContext c, int x, int y, int z);

    Mask ALL = new Const(true);

    static Mask parse(String text) {
        if (text == null || text.isBlank()) {
            return ALL;
        }
        Parser p = new Parser(text.trim());
        Mask m = p.or();
        p.skipWs();
        if (p.pos < p.s.length()) {
            throw new IllegalArgumentException(Tr.t("mask.mask_syntax_error_near", p.s.substring(p.pos)));
        }
        return m;
    }

    default boolean isAll() {
        return this instanceof Const c && c.value;
    }

    record Const(boolean value) implements Mask {
        public boolean test(MaskContext c, int x, int y, int z) {
            return value;
        }
    }

    record Blocks(BlockMask list) implements Mask {
        public boolean test(MaskContext c, int x, int y, int z) {
            return list.matches(BlockStateString.parse(c.stateAt(x, y, z)));
        }
    }

    record Not(Mask inner) implements Mask {
        public boolean test(MaskContext c, int x, int y, int z) {
            return !inner.test(c, x, y, z);
        }
    }

    record And(List<Mask> parts) implements Mask {
        public boolean test(MaskContext c, int x, int y, int z) {
            for (Mask m : parts) {
                if (!m.test(c, x, y, z)) {
                    return false;
                }
            }
            return true;
        }
    }

    record Or(List<Mask> parts) implements Mask {
        public boolean test(MaskContext c, int x, int y, int z) {
            for (Mask m : parts) {
                if (m.test(c, x, y, z)) {
                    return true;
                }
            }
            return false;
        }
    }

    enum Flag implements Mask {
        AIR, SOLID, SURFACE, SKY, SEL, EXISTING;

        public boolean test(MaskContext c, int x, int y, int z) {
            return switch (this) {
                case AIR -> c.isAir(x, y, z);
                case SOLID -> c.isSolid(x, y, z);
                case EXISTING -> !c.isAir(x, y, z);
                case SURFACE -> !c.isAir(x, y, z) && (c.isAir(x + 1, y, z) || c.isAir(x - 1, y, z) || c.isAir(x, y + 1, z)
                        || c.isAir(x, y - 1, z) || c.isAir(x, y, z + 1) || c.isAir(x, y, z - 1));
                case SKY -> c.canSeeSky(x, y, z);
                case SEL -> c.inSelection(x, y, z);
            };
        }
    }

    record Biome(List<String> ids) implements Mask {
        public boolean test(MaskContext c, int x, int y, int z) {
            return ids.contains(c.biomeAt(x, y, z));
        }
    }

    record Offset(int dx, int dy, int dz, Mask inner) implements Mask {
        public boolean test(MaskContext c, int x, int y, int z) {
            return inner.test(c, x + dx, y + dy, z + dz);
        }
    }

    record Adjacent(Mask inner, boolean diagonal) implements Mask {
        public boolean test(MaskContext c, int x, int y, int z) {
            for (int dx = -1; dx <= 1; dx++) {
                for (int dy = -1; dy <= 1; dy++) {
                    for (int dz = -1; dz <= 1; dz++) {
                        int n = Math.abs(dx) + Math.abs(dy) + Math.abs(dz);
                        if (n == 0 || (!diagonal && n != 1)) {
                            continue;
                        }
                        if (inner.test(c, x + dx, y + dy, z + dz)) {
                            return true;
                        }
                    }
                }
            }
            return false;
        }
    }

    record Near(int radius, Mask inner) implements Mask {
        public boolean test(MaskContext c, int x, int y, int z) {
            int r2 = radius * radius;
            for (int dx = -radius; dx <= radius; dx++) {
                for (int dy = -radius; dy <= radius; dy++) {
                    for (int dz = -radius; dz <= radius; dz++) {
                        if ((dx | dy | dz) != 0 && dx * dx + dy * dy + dz * dz <= r2 && inner.test(c, x + dx, y + dy, z + dz)) {
                            return true;
                        }
                    }
                }
            }
            return false;
        }
    }

    /** Slope from the local height field (top surface of 3x3 columns), in degrees. */
    record Angle(double min, double max) implements Mask {
        public boolean test(MaskContext c, int x, int y, int z) {
            double hx = top(c, x + 1, y, z) - top(c, x - 1, y, z);
            double hz = top(c, x, y, z + 1) - top(c, x, y, z - 1);
            double deg = Math.toDegrees(Math.atan(Math.sqrt(hx * hx + hz * hz) / 2));
            return deg >= min && deg <= max;
        }

        private static int top(MaskContext c, int x, int y, int z) {
            int h = y;
            if (c.isAir(x, h, z)) {
                for (int i = 0; i < 8 && c.isAir(x, h, z); i++) {
                    h--;
                }
            } else {
                for (int i = 0; i < 8 && !c.isAir(x, h + 1, z); i++) {
                    h++;
                }
            }
            return h;
        }
    }

    record Height(int min, int max) implements Mask {
        public boolean test(MaskContext c, int x, int y, int z) {
            return y >= min && y <= max;
        }
    }

    record Source(Mask inner) implements Mask {
        public boolean test(MaskContext c, int x, int y, int z) {
            String s = c.sourceAt(x, y, z);
            if (s == null) {
                return true;
            }
            MaskContext src = new MaskContext() {
                public String stateAt(int a, int b, int d) {
                    return a == x && b == y && d == z ? s : c.stateAt(a, b, d);
                }

                public boolean tagged(String state, String tag) {
                    return c.tagged(state, tag);
                }

                public String biomeAt(int a, int b, int d) {
                    return c.biomeAt(a, b, d);
                }

                public boolean inSelection(int a, int b, int d) {
                    return c.inSelection(a, b, d);
                }

                public boolean canSeeSky(int a, int b, int d) {
                    return c.canSeeSky(a, b, d);
                }

                public boolean isSolid(int a, int b, int d) {
                    return a == x && b == y && d == z ? !BlockMask.isAir(BlockStateString.parse(s).id()) : c.isSolid(a, b, d);
                }

                public boolean isAir(int a, int b, int d) {
                    return a == x && b == y && d == z ? BlockMask.isAir(BlockStateString.parse(s).id()) : c.isAir(a, b, d);
                }
            };
            return inner.test(src, x, y, z);
        }
    }

    record Tag(String id) implements Mask {
        public boolean test(MaskContext c, int x, int y, int z) {
            return c.tagged(c.stateAt(x, y, z), id);
        }
    }

    record Properties(java.util.Map<String, String> wanted, boolean strict) implements Mask {
        public boolean test(MaskContext c, int x, int y, int z) {
            java.util.Map<String, String> has = BlockStateString.parse(c.stateAt(x, y, z)).properties();
            for (java.util.Map.Entry<String, String> e : wanted.entrySet()) {
                String v = has.get(e.getKey());
                if (v == null ? strict : !v.equals(e.getValue())) {
                    return false;
                }
            }
            return true;
        }
    }

    record Random(double share) implements Mask {
        public boolean test(MaskContext c, int x, int y, int z) {
            return java.util.concurrent.ThreadLocalRandom.current().nextDouble() < share;
        }
    }

    record Expr(Expression expression) implements Mask {
        public boolean test(MaskContext c, int x, int y, int z) {
            return expression.eval(x, y, z) > 0;
        }
    }

    // ------------------------------------------------------------------ parser

    final class Parser {
        final String s;
        int pos;

        Parser(String s) {
            this.s = s;
        }

        void skipWs() {
            while (pos < s.length() && Character.isWhitespace(s.charAt(pos))) {
                pos++;
            }
        }

        boolean eat(char ch) {
            skipWs();
            if (pos < s.length() && s.charAt(pos) == ch) {
                pos++;
                return true;
            }
            return false;
        }

        Mask or() {
            List<Mask> parts = new ArrayList<>();
            parts.add(and());
            while (eat('|')) {
                parts.add(and());
            }
            return parts.size() == 1 ? parts.getFirst() : new Or(parts);
        }

        Mask and() {
            List<Mask> parts = new ArrayList<>();
            parts.add(unary());
            while (eat('&')) {
                parts.add(unary());
            }
            return parts.size() == 1 ? parts.getFirst() : new And(parts);
        }

        Mask unary() {
            if (eat('!')) {
                return new Not(unary());
            }
            if (eat('(')) {
                Mask m = or();
                if (!eat(')')) {
                    throw new IllegalArgumentException(Tr.t("mask.mask_expected"));
                }
                return m;
            }
            if (eat('>')) {
                return new Offset(0, -1, 0, unary());
            }
            if (eat('<')) {
                return new Offset(0, 1, 0, unary());
            }
            if (eat('%')) {
                return new Random(number() / 100);
            }
            if (eat('$')) {
                List<String> ids = new ArrayList<>();
                do {
                    String id = word();
                    ids.add(id.contains(":") ? id : "minecraft:" + id);
                } while (eat(','));
                return new Biome(ids);
            }
            if (eat('=')) {
                String text = s.substring(pos);
                pos = s.length();
                return new Expr(Expression.parse(text, "x", "y", "z"));
            }
            if (eat('^')) {
                boolean strict = eat('=');
                int end = s.indexOf(']', pos);
                if (!eat('[') || end < 0) {
                    throw new IllegalArgumentException(Tr.t("mask.mask_syntax_error_near", s.substring(pos)));
                }
                String props = s.substring(pos, end);
                pos = end + 1;
                return new Properties(BlockStateString.parse("x[" + props + "]").properties(), strict);
            }
            skipWs();
            if (eat('#')) {
                if (eat('#')) {
                    String tag = word();
                    return new Tag(tag.contains(":") ? tag : "minecraft:" + tag);
                }
                String name = word();
                return switch (name.toLowerCase(Locale.ROOT)) {
                    case "air" -> Flag.AIR;
                    case "solid" -> Flag.SOLID;
                    case "surface" -> Flag.SURFACE;
                    case "sky", "canseesky" -> Flag.SKY;
                    case "sel", "selection", "region", "dregion", "dsel", "dselection" -> Flag.SEL;
                    case "existing" -> Flag.EXISTING;
                    default -> throw new IllegalArgumentException(Tr.t("mask.unknown_mask_flag", name));
                };
            }
            int start = pos;
            String name = word();
            if (eat('(')) {
                return function(name.toLowerCase(Locale.ROOT));
            }
            pos = start;
            return blocks();
        }

        String word() {
            skipWs();
            int start = pos;
            while (pos < s.length() && (Character.isLetterOrDigit(s.charAt(pos)) || "_:.-*/".indexOf(s.charAt(pos)) >= 0)) {
                pos++;
            }
            return s.substring(start, pos);
        }

        /** Block list: everything up to an unbracketed &, |, ) or end. Commas separate entries. */
        Mask blocks() {
            int depth = 0;
            int start = pos;
            while (pos < s.length()) {
                char ch = s.charAt(pos);
                if (ch == '[') {
                    depth++;
                } else if (ch == ']') {
                    depth--;
                } else if (depth == 0 && (ch == '&' || ch == '|' || ch == ')')) {
                    break;
                }
                pos++;
            }
            String text = s.substring(start, pos).trim();
            if (text.isEmpty()) {
                throw new IllegalArgumentException(Tr.t("mask.mask_the_block_is_empty"));
            }
            return new Blocks(BlockMask.parse(text));
        }

        double number() {
            skipWs();
            int start = pos;
            while (pos < s.length() && (Character.isDigit(s.charAt(pos)) || s.charAt(pos) == '-' || s.charAt(pos) == '.')) {
                pos++;
            }
            try {
                return Double.parseDouble(s.substring(start, pos));
            } catch (NumberFormatException e) {
                throw new IllegalArgumentException(Tr.t("mask.mask_number_expected", s.substring(start)));
            }
        }

        void comma() {
            if (!eat(',')) {
                throw new IllegalArgumentException(Tr.t("mask.mask_expected_2"));
            }
        }

        void close() {
            if (!eat(')')) {
                throw new IllegalArgumentException(Tr.t("mask.mask_expected"));
            }
        }

        Mask function(String name) {
            Mask m;
            switch (name) {
                // above(m): the block directly below matches m (WorldEdit's ">m"); below(m) the reverse.
                case "above" -> m = new Offset(0, -1, 0, or());
                case "below" -> m = new Offset(0, 1, 0, or());
                case "adjacent" -> m = new Adjacent(or(), false);
                case "neighbor", "neighbour" -> m = new Adjacent(or(), true);
                case "near" -> {
                    int r = (int) number();
                    comma();
                    m = new Near(Math.min(8, Math.max(1, r)), or());
                }
                case "offset" -> {
                    int dx = (int) number();
                    comma();
                    int dy = (int) number();
                    comma();
                    int dz = (int) number();
                    comma();
                    m = new Offset(dx, dy, dz, or());
                }
                case "angle" -> {
                    double a = number();
                    comma();
                    m = new Angle(a, number());
                }
                case "y" -> {
                    int a = (int) number();
                    comma();
                    m = new Height(a, (int) number());
                }
                case "biome" -> {
                    List<String> ids = new ArrayList<>();
                    do {
                        String id = word();
                        ids.add(id.contains(":") ? id : "minecraft:" + id);
                    } while (eat(','));
                    m = new Biome(ids);
                }
                case "src", "source" -> m = new Source(or());
                case "dst", "dest", "destination" -> m = or();
                default -> throw new IllegalArgumentException(Tr.t("mask.unknown_mask_function", name));
            }
            close();
            return m;
        }
    }
}
