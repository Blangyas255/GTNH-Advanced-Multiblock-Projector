package io.github.gtterminal;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import net.minecraft.block.Block;
import net.minecraft.client.Minecraft;
import net.minecraft.init.Blocks;
import net.minecraft.item.ItemBlock;
import net.minecraft.item.ItemStack;
import net.minecraft.util.EnumChatFormatting;
import net.minecraft.util.IIcon;

import com.gtnewhorizon.structurelib.alignment.constructable.IConstructable;
import com.gtnewhorizon.structurelib.alignment.enumerable.ExtendedFacing;
import com.gtnewhorizon.structurelib.structure.AutoPlaceEnvironment;
import com.gtnewhorizon.structurelib.structure.IStructureElement;
import com.gtnewhorizon.structurelib.structure.StructureDefinition;

import cpw.mods.fml.relauncher.Side;
import cpw.mods.fml.relauncher.SideOnly;

/**
 * Texture-only MRU for real previews. Never retain controllers, tile entities or worlds.
 * Catalogue entries use the client registry. A static outline is never a server build plan.
 */
@SideOnly(Side.CLIENT)
final class TemplateLibrary {

    static final int MODEL_LIMIT = 2500000;
    private static final int CAPACITY = 320000;
    private static final LinkedHashMap<Integer, PreviewMesh> recent = new LinkedHashMap<>(16, .75f, true);
    private static int total;
    private static PreviewMesh queued;
    private static java.lang.ref.WeakReference<PreviewMesh> projected;
    private static int offset;
    private static Blueprint.Node[] scene;
    private static boolean follow;
    private static Blueprint.Node[] rotated;
    private static int angle, sequence;
    private static ExtendedFacing sourceFace, destinationFace;
    private static BlueprintGeometry transform = BlueprintGeometry.ID;
    private static String help;
    private static long noticeUntil;

    static String help() {
        return help;
    }

    private static long waiting;
    private static String caption;

    static String caption() {
        return caption;
    }

    static boolean armed() {
        Blueprint.State state = Blueprint.latest;
        return follow && scene != null && state != null && state.index >= 0;
    }

    static int signature(ItemStack config) {
        int hash = config.stackSize;
        for (Option o : Option.ALL) if (o.numeric() || o == Option.HATCH) hash = 31 * hash + Settings.read(config, o);
        return 31 * hash + Settings.preferred(config);
    }

    static void remember(PreviewData d) {
        if (d.groups.isEmpty() || d.mesh.size() <= 1 || d.mesh.size() > CAPACITY) return;
        ItemStack item = d.groups.get(0).stack;
        if (item == null || !(item.getItem() instanceof ItemBlock)
            || !"gregtech.common.blocks.BlockMachines".equals(
                Block.getBlockFromItem(item.getItem())
                    .getClass()
                    .getName()))
            return;
        int id = item.getItemDamage();
        PreviewMesh prev = recent.remove(id);
        if (prev != null) {
            total -= prev.size();
            prev.clear();
        }
        PreviewMesh next = d.mesh;
        d.mesh = new PreviewMesh();
        for (int k = 0; k < next.size(); k++) {
            PreviewMesh.Cell c = next.at(k);
            if (c.sample == null && c.group >= 0 && c.group < d.groups.size()) c.sample = d.groups.get(c.group)
                .display();
        }
        next.detach();
        recent.put(id, next);
        total += next.size();
        while (total > CAPACITY || recent.size() > 8) {
            Iterator<PreviewMesh> it = recent.values()
                .iterator();
            PreviewMesh mesh = it.next();
            it.remove();
            total -= mesh.size();
            mesh.clear();
        }
    }

    static void clear() {
        LayoutScene.clearCache();
        for (PreviewMesh mesh : recent.values()) mesh.clear();
        recent.clear();
        total = 0;
        stopProjection();
    }

    static void stopProjection() {
        projected = null;
        queued = null;
        scene = rotated = null;
        caption = help = null;
        offset = 0;
        waiting = 0;
        follow = false;
        angle = sequence = 0;
        noticeUntil = 0;
        sourceFace = destinationFace = null;
        transform = BlueprintGeometry.ID;
    }

    static void project(PreviewMesh model, Blueprint.Node[] list, boolean armed) {
        Minecraft mc = Minecraft.getMinecraft();
        if (mc.theWorld == null || mc.thePlayer == null || model == null || list.length == 0) return;
        if (projected == null || projected.get() != model) {
            Hologram.reset(mc.theWorld);
            projected = new java.lang.ref.WeakReference<>(model);
            queued = model;
            offset = 0;
        }
        angle = sequence = 0;
        sourceFace = destinationFace = null;
        scene = rotated = list;
        follow = armed;
        if (armed) {
            Blueprint.latest = null;
            waiting = System.nanoTime() + 10000000000L;
        }
        locate(mc, null);
    }

    static boolean rotate(int direction) {
        Minecraft mc = Minecraft.getMinecraft();
        if (scene == null || mc.currentScreen != null
            || !mc.inGameHasFocus
            || mc.thePlayer == null
            || mc.theWorld == null
            || !Settings.ultimate(mc.thePlayer.getHeldItem())) return false;
        Blueprint.State state = Blueprint.latest;
        if (follow && (state == null || state.index < 0 || state.slot != mc.thePlayer.inventory.currentItem))
            return false;
        if (follow && state.index > 0) {
            notice("blue.fixed");
            return true;
        }
        int next = BlueprintGeometry.next(scene, angle, direction);
        if (next == angle) {
            notice("blue.rotation");
            return true;
        }
        angle = next;
        rotated = BlueprintGeometry.rotated(scene, angle);
        if (follow) Blueprint.turn(state, angle, ++sequence);
        noticeUntil = 0;
        locate(mc, follow ? state : null);
        return true;
    }

    static void airClick() {
        Minecraft mc = Minecraft.getMinecraft();
        Blueprint.State state = Blueprint.latest;
        if (!armed() || state == null || mc.thePlayer == null || mc.theWorld == null) return;
        if (mc.objectMouseOver != null
            && mc.objectMouseOver.typeOfHit != net.minecraft.util.MovingObjectPosition.MovingObjectType.MISS) return;
        Blueprint.sight(state, BlueprintGeometry.aim(mc.thePlayer), sequence);
    }

    private static void notice(String key) {
        help = "§e" + Panel.tr(key);
        noticeUntil = System.nanoTime() + 1800000000L;
    }

    static void followPointer(Minecraft mc) {
        if (scene == null || mc.thePlayer == null || mc.theWorld == null || mc.currentScreen != null) return;
        Blueprint.State s = follow ? Blueprint.latest : null;
        if (follow && (s == null || s.index < 0 || s.index >= scene.length)) return;
        locate(mc, s);
    }

    private static void locate(Minecraft mc, Blueprint.State state) {
        int index = state == null ? 0 : state.index;
        if (state != null && state.sequence >= sequence) {
            sequence = state.sequence;
            if (angle != state.angle) {
                Blueprint.Node[] synced = BlueprintGeometry.rotated(scene, state.angle);
                if (synced == null) {
                    Hologram.clear();
                    return;
                }
                angle = state.angle;
                rotated = synced;
            }
        }
        Blueprint.Node n = rotated[index];
        ExtendedFacing facing = n.facing;
        int x, y, z;
        boolean snap = false;
        if (index > 0) {
            x = state.x + n.x;
            y = state.y + n.y;
            z = state.z + n.z;
        } else {
            net.minecraft.util.MovingObjectPosition aim = mc.objectMouseOver;
            if (aim == null || aim.typeOfHit != net.minecraft.util.MovingObjectPosition.MovingObjectType.BLOCK) {
                int[] p = BlueprintGeometry.aim(mc.thePlayer);
                x = p[0];
                y = p[1];
                z = p[2];
            } else {
                x = aim.blockX;
                y = aim.blockY;
                z = aim.blockZ;
                net.minecraft.tileentity.TileEntity tile = mc.theWorld.getTileEntity(x, y, z);
                boolean reuse = false;
                if (tile != null) try {
                    IConstructable target = BuildManager.resolve(tile, aim.sideHit);
                    reuse = n.spec.matches(tile, target);
                    if (reuse && scene.length == 1) {
                        ExtendedFacing host = Blueprint.existing(tile, target);
                        if (host != null) {
                            facing = host;
                            snap = true;
                        }
                    }
                } catch (RuntimeException | LinkageError ignored) {}
                if (!reuse) {
                    net.minecraftforge.common.util.ForgeDirection d = net.minecraftforge.common.util.ForgeDirection
                        .getOrientation(aim.sideHit);
                    x += d.offsetX;
                    y += d.offsetY;
                    z += d.offsetZ;
                }
            }
        }
        Blueprint.Node old = scene[index];
        if (sourceFace != old.facing || destinationFace != facing) {
            sourceFace = old.facing;
            destinationFace = facing;
            transform = BlueprintGeometry.between(sourceFace, destinationFace);
        }
        Hologram.move(
            x - transform.x(old.x, old.y, old.z),
            y - transform.y(old.x, old.y, old.z),
            z - transform.z(old.x, old.y, old.z),
            transform);
        if (follow || mc.currentScreen == null) {
            caption = Panel.tr("blue.hud", index + 1, scene.length, n.spec.item.getDisplayName(), x, y, z);
            if (System.nanoTime() >= noticeUntil) help = Panel.tr(
                "blue.aim",
                Panel.tr(
                    "blue.side" + facing.getDirection()
                        .ordinal()),
                Panel.tr(
                    index > 0 ? "blue.fixed" : snap ? "blue.snap" : follow ? "blue.rotateKeys" : "blue.previewKeys"));
        }
    }

    static void frame() {
        if (scene == null) return;
        Minecraft mc = Minecraft.getMinecraft();
        if (mc.theWorld == null || mc.thePlayer == null) {
            stopProjection();
            return;
        }
        if (!follow && !Settings.ultimate(mc.thePlayer.getHeldItem())) {
            Hologram.clear();
            return;
        }
        if (follow) {
            Blueprint.State s = Blueprint.latest;
            if (s == null) {
                if (System.nanoTime() > waiting) {
                    Hologram.clear();
                    return;
                }
            } else if (s.index < 0 || s.index >= scene.length
                || s.dim != mc.thePlayer.dimension
                || s.slot != mc.thePlayer.inventory.currentItem) {
                    Hologram.clear();
                    return;
                }
        }
        if (queued == null) return;
        offset = queued.project(mc.theWorld, offset);
        if (offset >= queued.size()) {
            Hologram.finish();
            queued = null;
        }
    }

    static final class Entry {

        final ItemStack item;
        final int id;
        final String historyKey;
        final Blueprint.Spec spec;
        final String title, search;
        int plan = -1;

        Entry(Blueprint.Spec spec) {
            this.spec = spec;
            item = spec.item;
            id = spec.id;
            ItemStack s = item;
            title = EnumChatFormatting.getTextWithoutFormattingCodes(s.getDisplayName());
            historyKey = TemplateHistory.key(id, spec.name);
            search = TemplateSearch.index(title, id, spec.name);
        }

        PreviewMesh cached(ItemStack trigger) {
            PreviewMesh mesh = recent.get(id);
            return mesh != null && mesh.signature == signature(trigger) && mesh.reusable() ? mesh : null;
        }

        boolean viewed() {
            return recent.containsKey(id);
        }
    }

    static List<Entry> list(ItemStack tool) {
        List<Entry> all = new ArrayList<>();
        try {
            Class<?> api = Class.forName("gregtech.api.GregTechAPI");
            Object[] registry = (Object[]) api.getField("METATILEENTITIES")
                .get(null);
            Block host = (Block) api.getField("sBlockMachines")
                .get(null);
            for (int id = 1; id < registry.length && id < 32767; id++) {
                if (!(registry[id] instanceof IConstructable)) continue;
                try {
                    Entry e = new Entry(
                        new Blueprint.Spec(
                            new ItemStack(host, 1, id),
                            registry[id],
                            registry[id].getClass()
                                .getName(),
                            id));
                    for (int k = 0; k < Plans.LIMIT; k++) {
                        net.minecraft.nbt.NBTTagCompound p = Plans.entry(tool, k);
                        if (p != null && p.getInteger("id") == id
                            && registry[id].getClass()
                                .getName()
                                .equals(p.getString("owner"))) {
                            e.plan = k;
                            break;
                        }
                    }
                    all.add(e);
                } catch (RuntimeException | LinkageError broken) {}
            }
            for (int i = -1; i >= -3; i--) {
                Blueprint.Spec s = Blueprint.lookup(i);
                if (s != null) try {
                    all.add(new Entry(s));
                } catch (RuntimeException | LinkageError ignored) {}
            }
            all.sort(
                java.util.Comparator.comparingInt((Entry e) -> e.plan >= 0 ? 0 : e.viewed() ? 1 : e.id > 0 ? 2 : 3)
                    .thenComparingInt(e -> e.id));
        } catch (ReflectiveOperationException | RuntimeException | LinkageError unavailable) {}
        return all;
    }

    // Ask an unregistered controller for its hint pieces. The registry definition
    // remains the fallback for providers without a factory or a usable preview.
    static final class Guide {

        final PreviewMesh mesh = new PreviewMesh();
        private final ArrayDeque<TerminalWalk.Cursor> pieces = new ArrayDeque<>();
        private final IdentityHashMap<IStructureElement<?>, IIcon[]> samples = new IdentityHashMap<>();
        private final IdentityHashMap<IStructureElement<?>, short[]> colors = new IdentityHashMap<>();
        private final IdentityHashMap<IStructureElement<?>, ItemStack> shownItems = new IdentityHashMap<>();
        private final ItemStack trigger, host;
        private final Object owner;
        private ColdPreview detached;
        private final IdentityHashMap<TerminalWalk.Cursor, ItemStack> overrides = new IdentityHashMap<>();
        private ItemStack current;
        private TerminalWalk.Cursor last;
        private final AutoPlaceEnvironment env;
        boolean partial, done;
        private NativePlan.Path locating;
        private final IIcon[] controller;
        private final boolean plate;

        Guide(Entry entry, ItemStack prepared) throws ReflectiveOperationException {
            Object target = entry.spec.example;
            trigger = prepared;
            mesh.schematic = true;
            net.minecraft.entity.player.EntityPlayer player = Minecraft.getMinecraft().thePlayer;
            env = AutoPlaceEnvironment.fromLegacy((test, simulate, n) -> Collections.emptyMap(), player, msg -> {});
            host = entry.item;
            controller = icons(entry.item);
            plate = entry.id == -1;
            if (target instanceof MagicStructure) {
                MagicStructure magic = (MagicStructure) target;
                owner = magic.context();
                for (TerminalWalk.Part part : magic.layout(trigger)) add(part.elements, part.a, part.b, part.c);
                mesh.anchored = true;
                return;
            }
            String type = target.getClass()
                .getName();
            // Keep the established fast paths for extremely large, verified fixed layouts.
            if (!PreparedStructure.GOD.equals(type) && !PreparedStructure.CHIP.equals(type)
                && !StructureMaterials.STAR.equals(type)
                && !NativePlan.LHC.equals(type)) {
                detached = ColdPreview.create(entry.spec, trigger);
                if (detached != null) {
                    owner = detached.machine;
                    mesh.anchored = true;
                    mesh.basis = detached.basis;
                    partial = !detached.drawDirect(mesh);
                    if (detached.pieces != null) for (TemplatePieces.Piece part : detached.pieces) {
                        TerminalWalk.Cursor cursor = new TerminalWalk.Cursor(part.part);
                        pieces.add(cursor);
                        overrides.put(cursor, part.trigger);
                    }
                    return;
                }
            }
            owner = target;
            Object def = owner.getClass()
                .getMethod("getStructureDefinition")
                .invoke(owner);
            if (!(def instanceof StructureDefinition)) throw new IllegalArgumentException("Dynamic structure");
            StructureDefinition<?> data = (StructureDefinition<?>) def;
            Map<String, ? extends IStructureElement<?>[]> shapes = data.getStructures();
            mesh.anchored = true;
            if (PreparedStructure.GOD.equals(
                owner.getClass()
                    .getName())) {
                add(shapes.get("beam_shaft"), 63, 14, 1);
                add(shapes.get("first_ring"), 63, 14, -59);
                if (trigger.stackSize >= 2) add(shapes.get("second_ring"), 55, 11, -67);
                if (trigger.stackSize >= 3) add(shapes.get("third_ring"), 47, 13, -76);
            } else if (PreparedStructure.CHIP.equals(
                owner.getClass()
                    .getName()))
                add(shapes.get("main"), 88, 97, 11);
            else if (ColdPreview.EARTH.equals(type)) add(shapes.get("main"), 321, 321, 17);
            else if (StructureMaterials.STAR.equals(
                owner.getClass()
                    .getName()))
                add(shapes.get("main"), 62, 88, 15);
            else if (NativePlan.LHC.equals(
                owner.getClass()
                    .getName())) {
                        for (TerminalWalk.Part p : NativePlan.collider(data, trigger, ExtendedFacing.DEFAULT, 0, 0, 0))
                            add(p.elements, p.a, p.b, p.c);
                    } else {
                        boolean door = NativePlan.DOOR.equals(
                            owner.getClass()
                                .getName())
                            && shapes.containsKey("mainMiracleDoor");
                        String key = door ? "mainMiracleDoor"
                            : shapes.containsKey("main") ? "main"
                                : shapes.size() == 1 ? shapes.keySet()
                                    .iterator()
                                    .next() : principal(shapes);
                        if (key == null) throw new IllegalArgumentException("No fixed part");
                        IStructureElement<?>[] main = shapes.get(key);
                        if (main == null || main.length > TemplatePieces.MAX) throw new IllegalArgumentException();
                        partial = !door && shapes.size() > 1;
                        mesh.anchored = false;
                        locating = new NativePlan.Path(main);
                        locating.locate(data, key);
                        locating.locateSparsePreview(data, key);
                    }
        }

        // A named main piece is useful as a partial outline for new providers.
        // Ambiguous names never authorize a placement or a bill.
        private static String principal(Map<String, ? extends IStructureElement<?>[]> shapes) {
            String best = null;
            for (String name : shapes.keySet()) {
                if (name == null) continue;
                String key = name.toLowerCase(java.util.Locale.ROOT);
                if (!(key.startsWith("main") || key.endsWith("main") || key.equals("base") || key.equals("controller")))
                    continue;
                if (best != null) return null;
                best = name;
            }
            return best;
        }

        private void add(IStructureElement<?>[] elements, int a, int b, int c) {
            if (elements == null || elements.length > TemplatePieces.MAX)
                throw new IllegalArgumentException("Unsupported piece");
            pieces.add(
                new TerminalWalk.Cursor(new TerminalWalk.Part(elements, ExtendedFacing.DEFAULT, 0, 0, 0, a, b, c)));
        }

        private static IIcon[] icons(ItemStack s) {
            IIcon[] resolved = PreviewMaterial.icons(s);
            if (resolved != null) return resolved;
            IIcon[] icons = new IIcon[6];
            Block b = Block.getBlockFromItem(s.getItem());
            try {
                if (b != null && b != Blocks.air && s.getItemDamage() >= 0 && s.getItemDamage() < 16)
                    for (int side = 0; side < 6; side++) icons[side] = b.getIcon(side, s.getItemDamage());
            } catch (RuntimeException | LinkageError bad) {}
            for (int side = 0; side < 6; side++)
                if (icons[side] == null) icons[side] = Blocks.iron_block.getIcon(side, 0);
            return icons;
        }

        private static final IIcon[] EMPTY = new IIcon[0];

        @SuppressWarnings("unchecked")
        private IIcon[] sample(IStructureElement<?> e, int[] p) {
            try {
                // StructureLib's explicit air and optional air fallbacks are empty
                // voxels, not two additional bricks or unresolved hint blocks.
                IStructureElement<?> air = com.gtnewhorizon.structurelib.structure.StructureUtility.isAir();
                if (e == air || TemplateRules.air(e, owner)) return EMPTY;
                if (e instanceof com.gtnewhorizon.structurelib.structure.IStructureElementChain)
                    for (IStructureElement<?> part : ((com.gtnewhorizon.structurelib.structure.IStructureElementChain<?>) e)
                        .fallbacks()) if (part == air || TemplateRules.air(part, owner)) return EMPTY;
                ItemStack s = PreviewMaterial.sample(
                    owner,
                    e,
                    detached == null ? null : detached.world,
                    p[0],
                    p[1] + ColdPreview.Y,
                    p[2],
                    current,
                    env);
                if (s == null) s = TemplateRules.station(owner, e);
                if (s == null && detached != null) {
                    s = detached.suggestion(e, p[0], p[1], p[2], current);
                    if (s == null && detached.emptyHint()) return EMPTY;
                }
                IIcon[] faces = PreviewMaterial.icons(s);
                if (faces != null) {
                    shownItems.put(e, s);
                    colors.put(e, PreviewMaterial.tint(s));
                    return faces;
                }
            } catch (RuntimeException | LinkageError bad) {}
            return null;
        }

        void advance() {
            if (done) return;
            long until = System.nanoTime() + (mesh.size() > 32768 ? 4100000 : 1700000);
            try {
                int limit = mesh.size() > 32768 ? 32768 : 4096;
                if (locating != null) {
                    while (locating.scan.index < locating.elements.length && --limit > 0 && System.nanoTime() < until)
                        locating.step();
                    if (locating.scan.index < locating.elements.length) return;
                    int[] a = locating.anchor();
                    mesh.anchored = a != null;
                    if (a == null) {
                        partial = true;
                        a = new int[3];
                    }
                    add(locating.elements, a[0], a[1], a[2]);
                    locating = null;
                }
                while (!pieces.isEmpty() && --limit > 0 && System.nanoTime() < until) {
                    TerminalWalk.Cursor cur = pieces.getFirst();
                    if (cur.index >= cur.part.elements.length) {
                        pieces.remove();
                        overrides.remove(cur);
                        continue;
                    }
                    if (cur != last) {
                        ItemStack next = overrides.get(cur);
                        if (next == null) next = trigger;
                        if (current != null && !ItemStack.areItemStacksEqual(current, next)) {
                            samples.clear();
                            colors.clear();
                            shownItems.clear();
                        }
                        current = next;
                        last = cur;
                    }
                    if (mesh.size() >= MODEL_LIMIT) {
                        partial = true;
                        break;
                    }
                    IStructureElement<?> e = cur.part.elements[cur.index];
                    if (cur.navigate(e)) continue;
                    IIcon[] icon = samples.get(e);
                    if (icon == null && !samples.containsKey(e)) {
                        icon = sample(e, cur.position());
                        samples.put(e, icon);
                        if (icon == null && Boolean.getBoolean("gtterminal.traceTemplates"))
                            java.util.logging.Logger.getLogger("gtterminal")
                                .info(
                                    "Missing template element " + owner.getClass()
                                        .getName()
                                        + " "
                                        + e.getClass()
                                            .getName());
                    }
                    if (icon == EMPTY) {
                        cur.advance();
                        continue;
                    }
                    if (icon != null) {
                        int[] p = cur.position();
                        mesh.element = e;
                        PreviewMesh.Cell added = mesh.put(p[0], p[1], p[2], icon, colors.get(e), 0);
                        if (added == null) partial = true;
                        else added.sample = shownItems.get(e);
                    } else partial = true;
                    cur.advance();
                }
                if (!pieces.isEmpty() && mesh.size() < MODEL_LIMIT) return;
            } catch (RuntimeException | LinkageError failure) {
                partial = true;
            }
            mesh.element = null;
            if (mesh.anchored) {
                PreviewMesh.Cell anchor = mesh.put(0, 0, 0, controller, null, 0);
                if (anchor == null) partial = true;
                else {
                    anchor.sample = host;
                    if (plate) anchor.plate = true;
                }
            }
            pieces.clear();
            samples.clear();
            colors.clear();
            shownItems.clear();
            overrides.clear();
            last = null;
            mesh.finish();
            done = true;
        }
    }
}
