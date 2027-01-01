package io.github.gtterminal;

import java.nio.FloatBuffer;
import java.util.Arrays;
import java.util.Random;

import net.minecraft.util.IIcon;

import com.gtnewhorizon.structurelib.alignment.enumerable.ExtendedFacing;

final class ProjectorTest {

    private static int count;

    private static void check(boolean ok) {
        if (!ok) throw new AssertionError("Projector check " + count);
        count++;
    }

    private static void modelHistory() {
        java.util.List<String> freed = new java.util.ArrayList<>();
        ModelHistory<String, String> cache = new ModelHistory<>(3, 6, String::equals, String::length, freed::add);
        cache.save("A", "aa");
        cache.save("B", "bb");
        cache.save("C", "cc");
        check(cache.take("missing") == null);
        String a = cache.take(new String("A"));
        check("aa".equals(a) && cache.take("A") == null);
        cache.save("A", a);
        cache.save("D", "dd");
        check(freed.equals(Arrays.asList("bb")));
        cache.save("D", "dddd");
        check(freed.equals(Arrays.asList("bb", "dd", "cc")));
        cache.save("X", "oversized");
        check(cache.take("A") == null && cache.take("D") == null);
        check("oversized".equals(cache.take("X")));
        cache.save("Y", "yy");
        cache.clear();
        cache.clear();
        check(freed.equals(Arrays.asList("bb", "dd", "cc", "aa", "dddd", "yy")));
    }

    private static void geometry() {
        int[] initial = { -213, 7, 463 }, abc = new int[3], world = new int[3];
        FloatBuffer matrix = FloatBuffer.allocate(16);
        for (ExtendedFacing f : ExtendedFacing.VALUES) {
            f.getOffsetABC(initial, abc);
            for (ExtendedFacing target : ExtendedFacing.VALUES) {
                target.getWorldOffset(abc, world);
                BlueprintGeometry m = BlueprintGeometry.between(f, target);
                int x = initial[0], y = initial[1], z = initial[2];
                check(m.x(x, y, z) == world[0] && m.y(x, y, z) == world[1] && m.z(x, y, z) == world[2]);
                m.put(matrix);
                for (int d = 0; d < 3; d++) {
                    double pos = matrix.get(d) * (x + .5) + matrix.get(4 + d) * (y + .5)
                        + matrix.get(8 + d) * (z + .5)
                        + matrix.get(12 + d);
                    check(pos == world[d] + .5);
                }
            }
            for (int axis = 0; axis < 3; axis++) {
                int a = initial[0], b = initial[1], c = initial[2];
                for (int k = 0; k <= 4; k++) {
                    ExtendedFacing t = BlueprintGeometry.turn(f, axis, k);
                    check(t != null && BlueprintGeometry.turn(t, axis, -k) == f);
                    t.getWorldOffset(abc, world);
                    check(world[0] == a && world[1] == b && world[2] == c);
                    if (axis == 0) {
                        int v = b;
                        b = -c;
                        c = v;
                    }
                    if (axis == 1) {
                        int v = a;
                        a = -c;
                        c = v;
                    }
                    if (axis == 2) {
                        int v = a;
                        a = -b;
                        b = v;
                    }
                }
            }
        }
        Blueprint.Spec generic = new Blueprint.Spec(null, null, "test", 1);
        Blueprint.Node a = new Blueprint.Node(generic, ExtendedFacing.DEFAULT);
        Blueprint.Node b = new Blueprint.Node(generic, ExtendedFacing.DEFAULT);
        a.x = -17;
        a.y = 83;
        a.z = 512;
        b.x = 482;
        b.y = -11;
        b.z = -510;
        Blueprint.Node[] layout = { a, b };
        for (int k = 0; k < 4; k++) {
            Blueprint.Node[] rotated = BlueprintGeometry.rotated(layout, k);
            check(rotated != null && rotated[0].y == 83 && rotated[1].y == -11);
            int dx = b.x - a.x, dz = b.z - a.z;
            for (int i = 0; i < k; i++) {
                int old = dx;
                dx = -dz;
                dz = old;
            }
            check(rotated[1].x - rotated[0].x == dx && rotated[1].z - rotated[0].z == dz);
            Blueprint.Node[] inverse = BlueprintGeometry.rotated(rotated, (-k) & 3);
            check(inverse[1].x == b.x && inverse[1].z == b.z && inverse[1].facing == b.facing);
        }
        check(BlueprintGeometry.rotated(layout, 4) == null && BlueprintGeometry.rotated(layout, -1) == null);
        Blueprint.Node fixed = new Blueprint.Node(new Blueprint.Spec(null, null, "fixed", -1), ExtendedFacing.DEFAULT);
        check(BlueprintGeometry.next(new Blueprint.Node[] { a, fixed }, 0, 1) == 0);
        check(BlueprintGeometry.next(layout, 0, -1) == 3 && BlueprintGeometry.next(layout, 3, 1) == 0);
        check(Arrays.equals(BlueprintGeometry.ray(-.1, 61.62, -1, 0, 1, 0), new int[] { -1, 65, -1 }));
        check(Arrays.equals(BlueprintGeometry.ray(-.1, 61.62, -1, 0, -1, 0), new int[] { -1, 57, -1 }));
        check(Arrays.equals(BlueprintGeometry.ray(-.1, 61.62, -1, .6, 0, -.8), new int[] { 2, 61, -5 }));
    }

    private static void drag(int size, int travel, int min, int max) {
        check(TerminalLayout.offset(min - 1, travel, min, max) == 0);
        check(TerminalLayout.offset(max + 1, travel, min, max) == travel);
        check(TerminalLayout.valueAt(-1, travel, min, max) == min);
        check(TerminalLayout.valueAt(travel + 1, travel, min, max) == max);
        TerminalLayout.Drag drag = new TerminalLayout.Drag();
        int last = 0;
        for (int n = min; n <= max; n++) {
            int pixel = TerminalLayout.offset(n, travel, min, max);
            check(pixel >= last && pixel <= travel);
            check(2 * Math.abs(pixel * (max - min) - (n - min) * travel) <= max - min);
            last = pixel;
            // Several repeat counts can share a pixel. Grabbing either edge and
            // releasing without moving must preserve the exact original count.
            for (int grip : new int[] { 0, size / 2, size - 1 }) {
                int pointer = pixel + grip;
                check(drag.begin(pointer, size, travel, n, min, max) == n);
                check(drag.move(pointer, travel, min, max) == n);
                check(drag.move(-1, travel, min, max) == min);
                check(drag.move(travel + size, travel, min, max) == max);
                check(drag.move(pointer, travel, min, max) == n);
            }
        }
        // Start at one end and click the bare track at the other end.
        check(drag.begin(0, size, travel, max, min, max) == min);
        check(drag.begin(travel + size - 1, size, travel, min, min, max) == max);
        int previous = min;
        for (int d = 0; d <= travel; d++) {
            int value = TerminalLayout.valueAt(d, travel, min, max);
            check(value >= previous && value <= max);
            check(drag.move(d + size / 2, travel, min, max) == value);
            previous = value;
        }
    }

    private static void scrollbars() {
        for (int travel : new int[] { 58, 77, 150 })
            for (int max : new int[] { 9, 64, 99, 648 }) drag(10, travel, 1, max);
        check(TerminalLayout.thumbLength(42, 1, 4) == 11);
        check(TerminalLayout.thumbLength(42, 1, 337) == 8);
        check(TerminalLayout.thumbLength(180, 9, 13) == 125);
        for (int span : new int[] { 42, 84, 180, 336 }) {
            check(TerminalLayout.thumbLength(span, 9, 0) == span);
            check(TerminalLayout.thumbLength(span, 9, 9) == span);
            for (int total : new int[] { 13, 24, 337, 1024 }) {
                int shown = span == 180 ? 9 : span / 42;
                int size = TerminalLayout.thumbLength(span, shown, total);
                check(size >= 8 && size < span);
                drag(size, span - size, 0, total - shown);
            }
        }
        check(TerminalLayout.offset(4, 0, 0, 9) == 0);
        check(TerminalLayout.offset(4, 77, 4, 4) == 0);
        check(TerminalLayout.valueAt(42, 0, 1, 648) == 1);
        check(TerminalLayout.valueAt(42, 77, 4, 4) == 4);
        TerminalLayout.Drag fixed = new TerminalLayout.Drag();
        check(fixed.begin(6, 42, 0, 0, 0, 0) == 0 && fixed.move(90, 0, 0, 0) == 0);
    }

    private static void sidePanels() {
        // 854 x 480 at GUI scale 2. The two panels retain the original gap.
        check(TerminalLayout.homeX(427, false) == 125);
        check(TerminalLayout.homeX(427, true) == 36);
        check(TerminalLayout.paletteX(427, true) == 216);
        check(TerminalLayout.paletteY(240, 210) == 6);
        check(TerminalLayout.shelfColumns(427, false) == 6);
        check(TerminalLayout.shelfColumns(427, true) == 1);
        check(TerminalLayout.shelfColumns(416, true) == 0);
        check(TerminalLayout.shelfColumns(417, true) == 1);
        for (int width = 320; width <= 2048; width++) {
            int home = TerminalLayout.homeX(width, true);
            int palette = TerminalLayout.paletteX(width, true);
            check(home >= 0 && home + 176 <= width && palette >= 0 && palette + 182 <= width);
            if (width < TerminalLayout.SIDE) {
                check(palette == (width - 182) / 2 && TerminalLayout.shelfColumns(width, true) == 0);
            } else check(palette == home + 176 + 4);
            for (int i = 0; i < 2; i++) {
                boolean tiers = i == 1;
                int cols = TerminalLayout.shelfColumns(width, tiers);
                check(cols >= (tiers ? 0 : 3) && cols <= 12);
                int edge = tiers ? palette + 182 : TerminalLayout.homeX(width, false) + 176;
                int left = width - 2 - cols * 18;
                if (cols > 0) check(left >= edge + 4 && left + cols * 18 == width - 2);
                if (tiers && width >= TerminalLayout.SIDE && cols < 12) check(left - edge < 4 + 18);
            }
        }
    }

    private static void ui() {
        sidePanels();
        scrollbars();
        int cases = 0;
        for (int width = 320; width <= 2048; width += width < 450 ? 1 : 11)
            for (int height = 240; height <= 1180; height += height < 285 ? 1 : 31) {
                for (int flags = 0; flags < 4; flags++) {
                    boolean library = (flags & 1) != 0, settings = (flags & 2) != 0;
                    TerminalLayout b = new TerminalLayout(width, height, library, settings);
                    TerminalLayout choices = new TerminalLayout(width, height, library, settings, true);
                    if (!library) {
                        check(choices.modelX >= TerminalLayout.PICK_END + 8 && choices.showModel());
                        check(!choices.controls || choices.modelX + choices.modelW < choices.right);
                        check(choices.modelX + choices.modelW <= width - 6);
                    }
                    int py = TerminalLayout.paletteY(height, 208);
                    check(py >= 4 && py + 208 <= height - 24);
                    check(b.libraryTop + b.gridHeight + 78 == b.y + b.h - 3);
                    for (int row = 0; row < b.rows; row++) {
                        check(b.cardHeight(row) >= 33);
                        check(b.rowAt(b.rowY(row)) == row);
                        check(b.rowAt(b.rowY(row + 1) - 1) == row);
                    }
                    check(b.libraryTop >= b.y + 20 && b.libraryTop < b.top);
                    check(b.top + 132 <= b.y + b.h);
                    check(!b.controls || !library || b.right >= b.left + 176);
                    if (b.showModel()) {
                        check(b.modelX >= b.x && b.modelX + b.modelW <= b.x + b.w && b.modelY + b.modelH <= b.y + b.h);
                        check(!b.controls || b.modelX + b.modelW <= b.right);
                        check(!library || b.modelX >= b.left + 176);
                    }
                    int home = TerminalLayout.homeX(width, settings),
                        palette = TerminalLayout.paletteX(width, settings);
                    check(home >= 0 && home + 176 <= width);
                    if (settings) check(
                        palette >= 0 && palette + 182 <= width
                            && (width < TerminalLayout.SIDE || palette >= home + 176));
                    int x = TerminalLayout.dialogX(width, library), v = TerminalLayout.variantsX(width);
                    check(x - 23 >= 0 && x + 178 <= width && v >= 0 && v + 178 <= width);
                    if (width >= 390 && library) check(x + 178 <= v);
                    cases++;
                }
            }
        for (int n = 0; n <= 128; n++) for (int size = 1; size <= 8; size++) for (int page = 0; page < 25; page++) {
            int j = TerminalLayout.resizePage(page, 6, size, n);
            check(j >= 0 && (n == 0 ? j == 0 : j * size < n));
        }
        int boxes = 0;
        for (int span = 9; span <= 400; span++)
            for (int size = 0; size <= span - 2 * TerminalLayout.insetForLabel(span); size++) {
                int pad = TerminalLayout.insetForLabel(span);
                for (int pixels = 1; pixels <= 4; pixels++) for (int wide = 0; wide <= 1; wide++) {
                    float left = TerminalLayout.textX(span, size, 1, 9, pixels, wide == 1);
                    float right = span - left - Math.max(0, size - (wide == 1 ? 1.5f : 1f));
                    check(Math.min(left, right) + .0001f >= pad && Math.abs(left - right) * pixels < 1.001f);
                }
                boxes++;
            }
        for (int pixels = 1; pixels <= 4; pixels++) for (int h = 9; h <= 35; h++) {
            for (int i = 0; i < 3; i++) {
                float middle = i == 0 ? 3.5f : i == 1 ? 4f : 4.5f;
                float y = TerminalLayout.textY(h, 1, 9, pixels, i == 1, i == 2);
                check(Math.abs(y + middle - .5f * h) * pixels <= .501f);
            }
        }
        for (int i = 0; i < 6; i++) check(TerminalLayout.homeRow(40, i) == 87 + 16 * i);
        for (int h = 6; h <= 40; h++) for (int span = h; span < 96; span++) for (int style = 0; style <= 5; style++) {
            int face = TerminalLayout.faceHeight(h, style);
            check(h - face == (style >= 4 ? 0 : Math.min(2, h - 5)));
            int inner = TerminalLayout.middle(37, span, face);
            check(Math.abs(2 * (inner - 37) + face - span) <= 1);
            if (style == 0) check(TerminalLayout.buttonRow(37, span, h) == inner);
        }
        int row = TerminalLayout.PICK_LEFT + TerminalLayout.PICK_MARGIN;
        int key = TerminalLayout.middle(row, TerminalLayout.PICK_ROW, TerminalLayout.PICK_NAME);
        check(key - row == 2 && row + TerminalLayout.PICK_ROW - key - TerminalLayout.PICK_NAME == 2);
        check(key - TerminalLayout.PICK_LEFT == TerminalLayout.PICK_END - key - TerminalLayout.PICK_NAME);
        check(2 * TerminalLayout.PICK_MARGIN + TerminalLayout.PICK_ROW == TerminalLayout.PICK_WIDTH);
        check(TerminalLayout.FIELD_PAD >= 4 && 48 - 2 * TerminalLayout.FIELD_PAD >= 4 * 9);
        check(44 - 2 * TerminalLayout.insetForLabel(44) >= 4 * 9);
        System.out.println(
            "PASS: " + boxes + " caption sizes with centered single- and double-width glyphs at GUI scales 1 to 4");
        System.out.println("PASS: " + cases + " scaled GUI layouts and page/slider bounds");
    }

    private static void packets() {
        // Logic-only codec test. No FML initialization or connection.
        io.netty.buffer.ByteBuf b = io.netty.buffer.Unpooled.buffer(128);
        try {
            SectionNotice notice = new SectionNotice();
            b.writeInt(-7)
                .writeInt(-11)
                .writeInt(23)
                .writeShort(0x8001);
            notice.fromBytes(b);
            check(
                notice.size == 1 && notice.dimension == -7
                    && notice.x[0] == -11
                    && notice.z[0] == 23
                    && notice.bits[0] == 0x8001);
            b.clear();
            notice.toBytes(b);
            check(b.readableBytes() == 14);
            b.writeByte(0);
            notice.fromBytes(b);
            check(notice.size == 0);
            b.clear();
            b.writeInt(0)
                .writeInt(Integer.MIN_VALUE)
                .writeInt(0)
                .writeShort(1);
            notice.fromBytes(b);
            check(notice.size == 0);
            b.clear();
            b.writeInt(0)
                .writeInt(0)
                .writeInt(0)
                .writeShort(0);
            notice.fromBytes(b);
            check(notice.size == 0);
            b.clear();
            b.writeZero(4 + 1025 * 10);
            notice.fromBytes(b);
            check(notice.size == 0);
            b.clear();
            b.clear();
            b.writeInt(-7)
                .writeInt(19)
                .writeInt(-11)
                .writeInt(23)
                .writeShort(0x8001);
            notice.fromBytes(b);
            check(notice.transaction == 19 && notice.size == 1);
            b.clear();
            notice.toBytes(b);
            check(b.readableBytes() == 18);
            VisualBatch gate = new VisualBatch();
            gate.accept(notice, 1L);
            check(
                gate.matches(-11, 0, 23) && gate.matches(-11, 15, 23)
                    && !gate.matches(-11, 1, 23)
                    && !gate.matches(-10, 0, 23));
            gate.keep("a", 300, 100);
            gate.keep("b", 400, 200);
            check(!gate.due(1000000000L));
            b.clear();
            b.writeInt(-7)
                .writeInt(-19);
            notice.fromBytes(b);
            gate.accept(notice, 1000000000L);
            Object section = new Object();
            gate.requested();
            gate.expect(section, 9);
            gate.complete(section, 9);
            check(!gate.afterFrame(1020000000L) && !gate.afterFrame(1090000000L) && !gate.afterFrame(1140000000L));
            gate.complete(section, 10);
            check(gate.afterFrame(1180000000L));
            java.util.ArrayList<Object> completed = new java.util.ArrayList<>();
            completed.add("c");
            gate.release(completed);
            check(completed.equals(Arrays.asList("a", "b", "c")) && !gate.active());
            Blueprint.State state = new Blueprint.State();
            state.session = 139;
            state.sequence = 321;
            state.index = 2;
            state.slot = 6;
            state.dim = -5;
            state.x = 12345;
            state.y = 180;
            state.z = -200000;
            state.angle = 3;
            state.toBytes(b);
            check(b.readableBytes() == 27);
            Blueprint.State ack = new Blueprint.State();
            ack.fromBytes(b);
            check(
                ack.index == 2 && ack.slot == 6
                    && ack.dim == -5
                    && ack.sequence == 321
                    && ack.angle == 3
                    && ack.session == 139);
            check(ack.x == 12345 && ack.y == 180 && ack.z == -200000);
            b.clear();
            state.angle = 4;
            state.toBytes(b);
            ack = new Blueprint.State();
            ack.fromBytes(b);
            check(ack.index < 0);
            for (int length = 0; length <= 40; length++) {
                b.clear();
                b.writeZero(length);
                Blueprint.Turn rotate = new Blueprint.Turn();
                rotate.fromBytes(b.duplicate());
                Blueprint.Air air = new Blueprint.Air();
                air.fromBytes(b.duplicate());
                check(rotate.session == 0 && air.session == 0);
                check(length == 9 || rotate.angle == -1);
            }
            Blueprint.Turn turn = new Blueprint.Turn();
            turn.session = 458;
            turn.sequence = 77;
            turn.angle = 2;
            b.clear();
            turn.toBytes(b);
            Blueprint.Turn other = new Blueprint.Turn();
            other.fromBytes(b);
            check(other.session == 458 && other.angle == 2 && other.sequence == 77);
            Blueprint.Air click = new Blueprint.Air();
            click.session = 711;
            click.sequence = 3;
            click.x = -990;
            click.y = 90;
            click.z = 423;
            b.clear();
            click.toBytes(b);
            Blueprint.Air target = new Blueprint.Air();
            target.fromBytes(b);
            check(
                target.session == 711 && target.sequence == 3 && target.x == -990 && target.y == 90 && target.z == 423);
        } finally {
            b.release();
        }
    }

    private static void meshIndex() {
        PreviewMesh mesh = new PreviewMesh();
        check(mesh.put(0, 0, 0, null, null, 0) == null);
        check(mesh.put(0, 0, 0, new IIcon[0], null, 0) == null);
        check(mesh.size() == 0 && mesh.cell(0, 0, 0) == null);
        IIcon[] icons = new IIcon[6];
        mesh.schematic = true;
        int[] order = new int[8192];
        Random random = new Random(65241);
        for (int i = 0; i < order.length; i++) {
            int swap = random.nextInt(i + 1);
            order[i] = order[swap];
            order[swap] = i;
        }
        // Shuffle all 64 positions of every page, including the sign bit.
        for (int v : order) mesh.add((v & 31) - 16, ((v >> 5) & 15) - 8, (v >> 9) - 8, icons, null, v);
        for (int i = 0; i < order.length; i++) {
            int v = order[i];
            int x = (v & 31) - 16, y = ((v >> 5) & 15) - 8, z = (v >> 9) - 8;
            PreviewMesh.Cell c = mesh.cell(x, y, z);
            check(c == mesh.at(i) && c.group == v && c.x == x && c.y == y && c.z == z);
            check(mesh.put(x, y, z, icons, null, 7) == c && c.group == 7);
            check(mesh.cell(x, y, z + 16) == null);
        }
        check(mesh.size() == order.length);
        mesh.clear();
        check(mesh.size() == 0 && mesh.cell(-1, -1, -1) == null);
        mesh.add(-1, -1, -1, icons, null, 1);
        check(mesh.cell(-1, -1, -1) == mesh.at(0) && mesh.cell(-2, -1, -1) == null);
    }

    static void run() {
        check(new TerminalLayout(427, 240, true, true).rows == 2);
        check(new TerminalLayout(480, 263, true, true).rows == 3);
        meshIndex();
        String chip = TemplateSearch.index("§a兰波顿工厂", 21010, "addon.LapotronChip");
        for (String key : new String[] { "兰波顿", "兰　波 顿", "lanbodun", "Lan Bo Dun Gong Chang", "LBDGC", "ＬＢＤ", "21010",
            "LapotronChip" }) check(chip.contains(TemplateSearch.normalize(key)));
        String forge = TemplateSearch.index("诸神之锻炉", 15411, "MTEForgeOfGods");
        for (String key : new String[] { "神锻", "shen duan", "sd", "zszdl", "zhushenzhiduanlu" })
            check(forge.contains(TemplateSearch.normalize(key)));
        check(!chip.contains("shenduan"));
        check(
            TemplateSearch.index("工业炼金塔", 1, "test")
                .contains("gyljt"));
        check(
            TemplateSearch.index("铝制", 2, "test")
                .contains("lvzhi"));
        IsolatedCasings.Bounds box = new IsolatedCasings.Bounds();
        box.include(100, 11, -97);
        box.include(-48, 174, -15);
        box.include(52, 60, -61);
        check(
            box.minX == -48 && box.minY == 11
                && box.minZ == -97
                && box.maxX == 100
                && box.maxY == 174
                && box.maxZ == -15);
        modelHistory();
        geometry();
        ui();
        packets();
        TemplateHistoryTest.run();
        for (int h : new int[] { 9, 10, 12, 15, 17, 21 }) for (int fh = 6; fh <= 30; fh++) {
            float scale = TerminalLayout.captionScale(h, fh, true);
            check(scale > 0 && scale <= 1 && scale * fh <= 8.001f && scale * fh < h);
        }
        check(TerminalLayout.tabX(125, 0) == 130 && TerminalLayout.tabX(125, 1) == 155);
        check(TerminalLayout.tabHeight(true) == 24 && TerminalLayout.tabHeight(false) == 22);
        System.out.println(
            "PASS: " + count
                + " projector checks, all "
                + ExtendedFacing.VALUES.length
                + " StructureLib facings, axis turns, camera matrices, crosshair and composite offsets");
    }
}
