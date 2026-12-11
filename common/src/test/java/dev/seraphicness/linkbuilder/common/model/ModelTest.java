package dev.seraphicness.linkbuilder.common.model;

import dev.seraphicness.linkbuilder.common.math.BlockPos;
import dev.seraphicness.linkbuilder.common.math.Box;
import dev.seraphicness.linkbuilder.common.math.Direction;
import dev.seraphicness.linkbuilder.common.math.Rotation3;
import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ModelTest {

    /** States: 1 = stone, 2 = other; stairs = 100 + facing ordinal + (top ? 10 : 0), slabs 200/201. Mirror on x adds 1000. */
    static final StateOps OPS = new StateOps() {
        @Override
        public int mirror(int state, int axis) {
            return axis == 0 ? state + 1000 : state;
        }

        @Override
        public int stairs(int state, Direction facing, boolean top) {
            return state == 1 ? 100 + facing.ordinal() + (top ? 10 : 0) : -1;
        }

        @Override
        public int slab(int state, boolean top) {
            return state == 1 ? (top ? 201 : 200) : -1;
        }

        @Override
        public Filler filler(String pattern) {
            return pattern == null || pattern.isBlank() ? null : (x, y, z) -> 7;
        }
    };

    static VoxelGrid box(int x0, int y0, int z0, int x1, int y1, int z1, int state) {
        VoxelGrid g = new VoxelGrid();
        for (int x = x0; x <= x1; x++) {
            for (int y = y0; y <= y1; y++) {
                for (int z = z0; z <= z1; z++) {
                    g.set(x, y, z, state);
                }
            }
        }
        return g;
    }

    static double[] centre(VoxelGrid g) {
        Box b = g.bounds();
        return new double[] { (b.min().x() + b.max().x() + 1) / 2.0, (b.min().y() + b.max().y() + 1) / 2.0, (b.min().z() + b.max().z() + 1) / 2.0 };
    }

    @Test
    void gridBasics() {
        VoxelGrid g = new VoxelGrid();
        for (int i = 0; i < 5000; i++) {
            g.set(i % 17 - 8, i / 17 - 100, -i, i);
        }
        assertEquals(5000, g.size());
        assertEquals(42, g.get(42 % 17 - 8, 42 / 17 - 100, -42));
        for (int i = 0; i < 5000; i += 2) {
            g.remove(i % 17 - 8, i / 17 - 100, -i);
        }
        assertEquals(2500, g.size());
        for (int i = 1; i < 5000; i += 2) {
            assertEquals(i, g.get(i % 17 - 8, i / 17 - 100, -i));
        }
        assertEquals(-1, g.get(0, 0, 0));
        assertEquals(-1048576, VoxelGrid.unpackX(VoxelGrid.pack(-1048576, 5, 1048575)));
        assertEquals(1048575, VoxelGrid.unpackZ(VoxelGrid.pack(-1048576, 5, 1048575)));
        assertEquals(new Box(new BlockPos(0, 0, 0), new BlockPos(2, 3, 4)), box(0, 0, 0, 2, 3, 4, 1).bounds());
        assertEquals(box(0, 0, 0, 2, 2, 2, 1), box(0, 0, 0, 2, 2, 2, 1).copy());
    }

    @Test
    void falloff() {
        Falloff d = Falloff.parse("");
        assertTrue(d.isDefault());
        assertEquals(1, d.at(0), 1e-9);
        assertEquals(0.5, d.at(0.5), 1e-9);
        assertEquals(0, d.at(1), 1e-9);
        Falloff f = Falloff.parse("1,0.5,0");
        assertEquals(0.75, f.at(0.25), 1e-9);
        assertEquals(0.25, f.at(0.75), 1e-9);
        assertEquals("1,0.5,0", f.text());
        assertEquals(f.text(), Falloff.parse(f.text()).text());
        assertThrows(IllegalArgumentException.class, () -> Falloff.parse("1"));
        assertThrows(IllegalArgumentException.class, () -> Falloff.parse("1,2"));
        assertThrows(IllegalArgumentException.class, () -> Falloff.parse("1,0,0,0,0,0,0,0,0,0"));
        assertThrows(IllegalArgumentException.class, () -> Falloff.parse("a,b"));
    }

    @Test
    void mirrorArrayRadialCurve() {
        VoxelGrid bar = box(0, 0, 0, 2, 0, 0, 1);
        VoxelGrid m = Modifiers.apply(bar, "mirror:axis=x", new double[] { 5, 0.5, 0.5 }, OPS);
        assertEquals(6, m.size());
        assertEquals(1001, m.get(9, 0, 0));
        assertEquals(1, m.get(0, 0, 0));
        assertEquals(24, Modifiers.apply(box(0, 0, 0, 2, 0, 0, 1), "mirror:axis=xyz", new double[] { 5, 5, 5 }, OPS).size());
        assertEquals(9, Modifiers.apply(bar, "array:count=3,dx=5", new double[3], OPS).size());
        assertEquals(3, Modifiers.apply(bar, "!array:count=3,dx=5", new double[3], OPS).size());
        assertEquals(9, Modifiers.apply(bar, "array:count=3,relative=true", new double[3], OPS).bounds().sizeX());
        VoxelGrid one = box(5, 0, 0, 5, 0, 0, 1);
        VoxelGrid r4 = Modifiers.apply(one, "radial:count=4,axis=y", new double[] { 0.5, 0.5, 0.5 }, OPS);
        assertEquals(4, r4.size());
        assertTrue(r4.has(0, 0, 5) && r4.has(-5, 0, 0) && r4.has(0, 0, -5));
        assertTrue(Modifiers.apply(box(5, 0, 0, 6, 0, 1, 1), "radial:count=6", new double[] { 0.5, 0.5, 0.5 }, OPS).size() >= 20);
        VoxelGrid c = Modifiers.apply(one, "curve:points=0/0/0|20/0/0,spacing=5", new double[] { 5.5, 0.5, 0.5 }, OPS);
        assertEquals(5, c.size());
        assertTrue(c.has(0, 0, 0) && c.has(20, 0, 0) && c.has(10, 0, 0));
        // Turned to follow the curve: a bar along +X follows a curve along +Z.
        VoxelGrid turned = Modifiers.apply(box(0, 0, 0, 2, 0, 0, 1), "curve:points=0/0/0|0/0/30,spacing=10,smooth=false", new double[] { 0.5, 0.5, 0.5 }, OPS);
        assertEquals(1, turned.bounds().sizeX());
        assertThrows(IllegalArgumentException.class, () -> Modifiers.apply(one, "curve:points=1/2/3", new double[3], OPS));
        assertThrows(IllegalArgumentException.class, () -> Modifiers.apply(one, "wobble:x=1", new double[3], OPS));
        assertThrows(IllegalArgumentException.class, () -> Modifiers.apply(one, "array:count=abc", new double[3], OPS));
    }

    @Test
    void surfaceModifiers() {
        VoxelGrid one = box(0, 0, 0, 0, 0, 0, 1);
        assertEquals(7, Modifiers.apply(one, "solidify:t=1", new double[3], OPS).size());
        VoxelGrid cube = box(0, 0, 0, 4, 4, 4, 1);
        assertEquals(98, Modifiers.apply(cube, "solidify:t=-1", new double[3], OPS).size());
        assertEquals(125 - 1, Modifiers.apply(cube, "solidify:t=-2", new double[3], OPS).size());
        VoxelGrid sm = Modifiers.apply(cube, "smooth:iterations=1,threshold=0.5", new double[3], OPS);
        assertTrue(sm.size() < 125 && sm.has(2, 2, 2) && !sm.has(0, 0, 0));
        assertEquals(1, sm.get(2, 2, 2));
        assertEquals(cube, Modifiers.apply(cube, "displace:amp=0", centre(cube), OPS));
        VoxelGrid big = box(0, 0, 0, 19, 3, 19, 1);
        VoxelGrid dy = Modifiers.apply(big, "displace:amp=2,scale=4,axis=y,seed=3", centre(big), OPS);
        assertNotEquals(big, dy);
        assertTrue(Math.abs(dy.size() - big.size()) < big.size() / 3);
        VoxelGrid dn = Modifiers.apply(big, "displace:amp=2,scale=4,seed=3", centre(big), OPS);
        assertNotEquals(big, dn);
        assertTrue(dn.bounds().sizeY() > 4 || dn.size() < big.size());
    }

    @Test
    void deformers() {
        VoxelGrid bar = box(0, 0, 0, 19, 0, 0, 1);
        VoxelGrid bent = Modifiers.apply(bar, "bend:axis=z,angle=90,along=x", centre(bar), OPS);
        assertTrue(bent.bounds().sizeY() >= 4, "ends lift: " + bent.bounds());
        assertTrue(bent.bounds().sizeX() < 20);
        assertTrue(Math.abs(bent.size() - 20) <= 10, "about as many cells: " + bent.size());
        VoxelGrid cube = box(0, 0, 0, 8, 8, 8, 1);
        assertEquals(cube, Modifiers.apply(cube, "twist:axis=y,angle=0", centre(cube), OPS));
        VoxelGrid slab = box(0, 0, 0, 8, 9, 0, 1);
        VoxelGrid tw = Modifiers.apply(slab, "twist:axis=y,angle=90", centre(slab), OPS);
        assertTrue(tw.bounds().sizeZ() > 5, "top turned: " + tw.bounds());
        VoxelGrid tp = Modifiers.apply(cube, "taper:axis=y,factor=0", centre(cube), OPS);
        assertTrue(tp.size() < 729 * 0.6 && tp.size() > 729 / 5 && tp.has(4, 0, 4) && !tp.has(0, 8, 0));
        VoxelGrid sc = Modifiers.apply(box(0, 0, 0, 3, 3, 3, 1), "scale:sx=2,sy=2,sz=2", new double[] { 2, 2, 2 }, OPS);
        assertEquals(512, sc.size());
        assertEquals(new Box(new BlockPos(-2, -2, -2), new BlockPos(5, 5, 5)), sc.bounds());
    }

    @Test
    void booleanModifier() {
        VoxelGrid cube = box(-5, -5, -5, 5, 5, 5, 1);
        double[] c = { 0.5, 0.5, 0.5 };
        VoxelGrid d = Modifiers.apply(cube, "boolean:op=difference,shape=sphere,r=3", c, OPS);
        assertTrue(d.size() < cube.size() && !d.has(0, 0, 0) && d.has(5, 5, 5));
        VoxelGrid i = Modifiers.apply(cube, "boolean:op=intersect,shape=box,rx=1,ry=1,rz=1", c, OPS);
        assertEquals(27, i.size());
        VoxelGrid u = Modifiers.apply(cube, "boolean:op=union,shape=box,r=1,ox=10,pattern=stone", c, OPS);
        assertEquals(cube.size() + 27, u.size());
        assertEquals(7, u.get(10, 0, 0));
        VoxelGrid u2 = Modifiers.apply(cube, "boolean:op=union,shape=box,r=1,ox=10", c, OPS);
        assertEquals(1, u2.get(10, 0, 0));
        assertThrows(IllegalArgumentException.class, () -> Modifiers.apply(cube, "boolean:shape=blob", c, OPS));
        assertThrows(IllegalArgumentException.class, () -> Modifiers.apply(cube, "boolean:op=xor", c, OPS));
    }

    @Test
    void bevel() {
        VoxelGrid cube = box(0, 0, 0, 4, 4, 4, 1);
        assertEquals(81, Bevel.apply(cube, 1, Bevel.Mode.CUT, Bevel.Edges.ALL, OPS).size());
        assertEquals(125 - 4 * 5, Bevel.apply(cube, 1, Bevel.Mode.CUT, Bevel.Edges.VERTICAL, OPS).size());
        VoxelGrid r2 = Bevel.apply(cube, 2, Bevel.Mode.CUT, Bevel.Edges.VERTICAL, OPS);
        assertEquals(125 - 4 * 5 * 3, r2.size());
        VoxelGrid st = Bevel.apply(cube, 1, Bevel.Mode.STAIRS, Bevel.Edges.HORIZONTAL, OPS);
        // Top edge towards east: stairs high on the west side, bottom half.
        assertEquals(100 + Direction.WEST.ordinal(), st.get(4, 4, 2));
        // Bottom edge towards north: upside down, high to the south.
        assertEquals(110 + Direction.SOUTH.ordinal(), st.get(2, 0, 0));
        assertEquals(1, st.get(2, 2, 2));
        VoxelGrid sl = Bevel.apply(cube, 1, Bevel.Mode.SLABS, Bevel.Edges.HORIZONTAL, OPS);
        assertEquals(200, sl.get(4, 4, 2));
        assertEquals(201, sl.get(2, 0, 4));
        // A material without stairs is cut.
        VoxelGrid other = box(0, 0, 0, 4, 4, 4, 2);
        assertFalse(Bevel.apply(other, 1, Bevel.Mode.STAIRS, Bevel.Edges.HORIZONTAL, OPS).has(4, 4, 2));
    }

    @Test
    void inset() {
        Set<Long> area = new HashSet<>();
        for (int x = 0; x < 5; x++) {
            for (int z = 0; z < 5; z++) {
                area.add(VoxelGrid.pack(x, 4, z));
            }
        }
        Inset.Split s = Inset.split(area, Direction.UP, 1);
        assertEquals(9, s.inner().size());
        assertEquals(16, s.frame().size());
        VoxelGrid cube = box(0, 0, 0, 4, 4, 4, 1);
        VoxelGrid in = Inset.apply(cube, s, Direction.UP, 2, (x, y, z) -> 9, null);
        assertEquals(125 - 18, in.size());
        assertEquals(9, in.get(2, 2, 2));
        assertFalse(in.has(2, 3, 2));
        VoxelGrid out = Inset.apply(cube, s, Direction.UP, -3, null, (x, y, z) -> 5);
        assertEquals(125 + 27, out.size());
        assertEquals(5, out.get(0, 4, 0));
        assertEquals(1, out.get(2, 7, 2));
    }

    @Test
    void bisect() {
        VoxelGrid cube = box(0, 0, 0, 3, 3, 3, 1);
        Bisect.Result r = Bisect.apply(cube, new double[] { 2, 2, 2 }, new double[] { 1, 0, 0 }, "remove_front", 0);
        assertEquals(32, r.grid().size());
        assertEquals(16, r.cut().size());
        assertTrue(r.cut().contains(VoxelGrid.pack(1, 0, 0)));
        Bisect.Result s = Bisect.apply(cube, new double[] { 2, 2, 2 }, new double[] { 1, 0, 0 }, "split", 3);
        assertEquals(64, s.grid().size());
        assertTrue(s.grid().has(6, 0, 0) && !s.grid().has(2, 0, 0) && s.grid().has(1, 0, 0));
        assertEquals(32, s.cut().size());
        assertThrows(IllegalArgumentException.class, () -> Bisect.apply(cube, new double[3], new double[3], "split", 0));
        assertThrows(IllegalArgumentException.class, () -> Bisect.apply(cube, new double[3], new double[] { 0, 1, 0 }, "chop", 0));
    }

    @Test
    void lattice() {
        VoxelGrid cube = box(0, 0, 0, 3, 3, 3, 1);
        Box b = cube.bounds();
        assertEquals(cube, Lattice.apply(cube, b, 2, Lattice.parse("", 2)));
        assertEquals(cube, Lattice.apply(cube, b, 3, Lattice.parse("", 3)));
        // Top four points up by 4: twice as tall, no holes.
        StringBuilder sb = new StringBuilder();
        for (int k = 0; k < 2; k++) {
            for (int j = 0; j < 2; j++) {
                for (int i = 0; i < 2; i++) {
                    sb.append(sb.isEmpty() ? "" : ";").append(j == 1 ? "0,4,0" : "0,0,0");
                }
            }
        }
        VoxelGrid tall = Lattice.apply(cube, b, 2, Lattice.parse(sb.toString(), 2));
        assertEquals(128, tall.size());
        assertEquals(8, tall.bounds().sizeY());
        assertThrows(IllegalArgumentException.class, () -> Lattice.parse("0,0,0", 2));
        assertEquals(cube, Lattice.apply(cube, b, 4, new double[64][3]));
        assertThrows(IllegalArgumentException.class, () -> Lattice.apply(cube, b, 5, new double[125][3]));
    }

    @Test
    void softMove() {
        // A floor with a block on it; the block box rises by 4, the floor around it bulges.
        VoxelGrid g = box(-10, 0, -10, 10, 0, 10, 1);
        g.set(0, 1, 0, 2);
        Box sel = new Box(new BlockPos(0, 1, 0), new BlockPos(0, 1, 0));
        VoxelGrid out = SoftMove.apply(g, sel, 0, 4, 0, 4, Falloff.SMOOTH);
        assertEquals(2, out.get(0, 5, 0));
        assertEquals(1, out.get(5, 0, 5));
        assertEquals(1, out.get(0, 4, 0), "the floor right under it is pulled up");
        assertFalse(out.has(0, 1, 0));
        assertTrue(out.bounds().max().y() == 5);
    }

    @Test
    void sculpt() {
        VoxelGrid floor = box(-10, -3, -10, 10, 0, 10, 1);
        double[] c = { 0.5, 1, 0.5 };
        VoxelGrid up = SculptField.apply(floor, c, 4, 1, Falloff.SMOOTH, SculptField.Kind.INFLATE, new double[3]);
        assertTrue(up.has(0, 1, 0), "inflated above the floor");
        assertEquals(1, up.get(0, 1, 0));
        VoxelGrid down = SculptField.apply(floor, c, 4, 1, Falloff.SMOOTH, SculptField.Kind.DEFLATE, new double[3]);
        assertFalse(down.has(0, 0, 0));
        VoxelGrid grab = SculptField.apply(floor, c, 4, 1, Falloff.SMOOTH, SculptField.Kind.GRAB, new double[] { 0, 3, 0 });
        assertTrue(grab.has(0, 2, 0));
        VoxelGrid blob = SculptField.apply(floor, c, 4, 1, Falloff.SMOOTH, SculptField.Kind.BLOB, new double[3]);
        assertTrue(blob.has(0, 2, 0));
        VoxelGrid none = SculptField.apply(floor, c, 4, 0, Falloff.SMOOTH, SculptField.Kind.INFLATE, new double[3]);
        assertTrue(none.has(0, 0, 0) && !none.has(0, 1, 0));
        assertThrows(IllegalArgumentException.class, () -> SculptField.kind("smear"));
        assertEquals(SculptField.Kind.PINCH, SculptField.kind("pinch"));
    }

    @Test
    void imageAndProjection() {
        int red = 0xFFFF0000, blue = 0xFF0000FF;
        int[] img = { red, blue, blue, red };
        int[] q = ImageQuant.quantize(img, 2, 2, 4, 4, new int[] { 0x0000F0, 0xF00000 }, false);
        assertEquals(1, q[0]);
        assertEquals(0, q[3]);
        assertEquals(0, q[12]);
        int[] half = ImageQuant.quantize(new int[] { 0xFF808080 }, 1, 1, 8, 8, new int[] { 0x000000, 0xFFFFFF }, true);
        int whites = 0;
        for (int v : half) {
            whites += v;
        }
        assertTrue(whites > 16 && whites < 48, "dithered grey: " + whites);
        assertEquals(-1, ImageQuant.quantize(new int[] { 0x00FFFFFF }, 1, 1, 1, 1, new int[] { 0 }, false)[0]);
        VoxelGrid cube = box(0, 0, 0, 3, 3, 3, 1);
        Box b = cube.bounds();
        int[] image = new int[16];
        java.util.Arrays.fill(image, 5);
        assertEquals(16, Projection.paint(cube, b, Direction.DOWN, false, 1, image).size());
        assertTrue(Projection.paint(cube, b, Direction.DOWN, false, 1, image).has(0, 3, 0));
        assertEquals(32, Projection.paint(cube, b, Direction.EAST, false, 2, image).size());
        assertEquals(64, Projection.paint(cube, b, Direction.NORTH, true, 1, image).size());
        image[0] = -1;
        assertEquals(15, Projection.paint(cube, b, Direction.DOWN, false, 1, image).size());
        assertFalse(Projection.paint(cube, b, Direction.DOWN, false, 1, image).has(0, 3, 0));
    }

    @Test
    void sweep() {
        List<double[]> line = List.of(new double[] { 0.5, 0.5, 0.5 }, new double[] { 10.5, 0.5, 0.5 });
        VoxelGrid tube = Sweep.generate(line, false, Sweep.circle(1, false), 0, (x, y, z) -> 3);
        assertEquals(55, tube.size());
        assertEquals(3, tube.get(5, 1, 0));
        VoxelGrid sq = Sweep.generate(line, false, Sweep.square(2, true), 0, (x, y, z) -> 3);
        assertEquals(16 * 11, sq.size());
        assertFalse(sq.has(5, 0, 0));
        VoxelGrid twisted = Sweep.generate(line, false, List.of(new Sweep.Cell(0, 3, 4)), 180, null);
        assertTrue(twisted.has(0, 3, 0) && twisted.has(10, -3, 0));
        VoxelGrid ring = Sweep.generate(List.of(new double[] { 10.5, 0.5, 0.5 }, new double[] { 0.5, 0.5, 10.5 }, new double[] { -9.5, 0.5, 0.5 },
                new double[] { 0.5, 0.5, -9.5 }), true, Sweep.circle(0, false), 0, null);
        assertTrue(ring.size() > 40 && ring.has(10, 0, 0) && !ring.has(0, 0, 0));
        assertThrows(IllegalArgumentException.class, () -> Sweep.generate(List.of(new double[3]), false, Sweep.circle(1, false), 0, null));
    }

    @Test
    void nodes() {
        NodeGraph.Sources src = new NodeGraph.Sources() {
            public VoxelGrid selection() {
                return box(-1, 0, -1, 1, 0, 1, 2);
            }

            public VoxelGrid clipboard() {
                return box(0, 0, 0, 0, 2, 0, 2);
            }
        };
        VoxelGrid s = NodeGraph.parse("a=shape(kind=box,r=2,pattern=stone)\nout=output(in=a)").evaluate(OPS, src);
        assertEquals(125, s.size());
        assertEquals(7, s.get(0, 0, 0));
        VoxelGrid m = NodeGraph.parse("a=shape(kind=box,r=0)\nb=transform(in=a,dx=3)\nc=mirror(in=b,axis=x)\nout=output(in=c)").evaluate(OPS, src);
        assertEquals(2, m.size());
        assertTrue(m.has(3, 0, 0) && m.has(-3, 0, 0));
        VoxelGrid u = NodeGraph.parse("a=selection()\nb=clipboard()\nc=transform(in=b,dx=5)\nd=boolean(op=union,in=a,c);e=array(in=d,count=2,dy=10);out=output(in=e)")
                .evaluate(OPS, src);
        assertEquals(24, u.size());
        VoxelGrid sc = NodeGraph.parse("g=shape(kind=box,rx=10,ry=0,rz=10)\nt=clipboard()\ns=scatter(in=g,t,count=5,spacing=4,seed=2,turn=true)\nout=output(in=s)")
                .evaluate(OPS, src);
        assertEquals(441 + 15, sc.size());
        VoxelGrid mat = NodeGraph.parse("a=selection()\nb=material(in=a,pattern=gold_block)\nout=output(in=b)").evaluate(OPS, src);
        assertEquals(7, mat.get(0, 0, 0));
        VoxelGrid n = NodeGraph.parse("a=shape(kind=box,r=8)\nb=noise(in=a,scale=4,threshold=0.5,seed=3)\nout=output(in=b)").evaluate(OPS, src);
        assertTrue(n.size() > 100 && n.size() < 17 * 17 * 17);
        assertThrows(IllegalArgumentException.class, () -> NodeGraph.parse("a=mirror(in=b)\nb=mirror(in=a)\nout=output(in=a)").evaluate(OPS, src));
        assertThrows(IllegalArgumentException.class, () -> NodeGraph.parse("a=blob()"));
        assertThrows(IllegalArgumentException.class, () -> NodeGraph.parse("a=scatter(in=x)\nout=output(in=a)").evaluate(OPS, src));
        assertThrows(IllegalArgumentException.class, () -> NodeGraph.parse("a=mirror()\nout=output(in=a)").evaluate(OPS, src));
        assertThrows(IllegalArgumentException.class, () -> NodeGraph.parse("a=mirror(in=zz)\nout=output(in=a)").evaluate(OPS, src));
        assertThrows(IllegalArgumentException.class, () -> NodeGraph.parse("nonsense"));
        assertThrows(IllegalArgumentException.class, () -> NodeGraph.parse("a=shape()\na=shape()"));
    }

    @Test
    void exactRotationTurnsStates() {
        StateOps counting = new StateOps() {
            @Override
            public int rotate(int state, Rotation3 r) {
                return state + 10 * r.quarters()[0];
            }
        };
        VoxelGrid one = box(5, 0, 0, 5, 0, 0, 1);
        VoxelGrid r = Modifiers.apply(one, "radial:count=4", new double[] { 0.5, 0.5, 0.5 }, counting);
        assertEquals(11, r.get(0, 0, 5));
        assertEquals(21, r.get(-5, 0, 0));
        assertEquals(31, r.get(0, 0, -5));
    }
}
