package io.github.gtterminal;

import java.util.ArrayDeque;
import java.util.logging.Level;
import java.util.logging.Logger;

import net.minecraft.block.Block;
import net.minecraft.client.Minecraft;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.item.ItemStack;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.IIcon;
import net.minecraft.world.World;
import net.minecraftforge.common.MinecraftForge;

import com.gtnewhorizon.structurelib.StructureLibAPI;
import com.gtnewhorizon.structurelib.alignment.constructable.ConstructableUtility;
import com.gtnewhorizon.structurelib.alignment.constructable.IConstructable;
import com.gtnewhorizon.structurelib.structure.IStructureElement;
import com.gtnewhorizon.structurelib.structure.IStructureElementChain;
import com.gtnewhorizon.structurelib.structure.IStructureWalker;

import cpw.mods.fml.common.FMLCommonHandler;
import cpw.mods.fml.common.eventhandler.SubscribeEvent;
import cpw.mods.fml.common.gameevent.TickEvent;
import cpw.mods.fml.relauncher.Side;
import cpw.mods.fml.relauncher.SideOnly;

@SideOnly(Side.CLIENT)
public final class TerminalPreview {

    private static final ArrayDeque<Piece<?>> pending = new ArrayDeque<>();
    private static TileEntity controller;
    private static boolean drawing;
    private static int size;
    private static PreviewData model;
    private static long lastPreviewFrame;
    private static Block nextBlock;
    private static int nextMeta;
    private static IConstructable subject;
    private static ItemStack parameters;
    private static boolean insideCell;
    private static Object projectedElement;
    private static com.gtnewhorizon.structurelib.structure.AutoPlaceEnvironment overlayEnv;
    private static final java.util.IdentityHashMap<Object, IIcon[]> overlaySamples = new java.util.IdentityHashMap<>();
    private static final java.util.IdentityHashMap<Object, short[]> overlayColors = new java.util.IdentityHashMap<>();

    private static void resetOverlay() {
        projectedElement = null;
        overlayEnv = null;
        overlaySamples.clear();
        overlayColors.clear();
        subject = null;
        parameters = null;
        nextBlock = null;
    }

    private static Marker marker;

    static boolean busy(PreviewData data) {
        return data != null && data == model;
    }

    static void release(PreviewData data) {
        if (model == data) clear();
        if (data != null) data.clear();
    }

    public static void material(Block block, int meta) {
        if (drawing) {
            nextBlock = block;
            nextMeta = meta;
        }
    }

    static void prepare(PreviewData data, TerminalMenu menu, ItemStack trigger) {
        clear();
        if (menu.controller == null) return;
        World w = menu.controller.getWorldObj();
        IConstructable target = BuildManager.resolve(menu.controller, menu.side);
        if (target == null || w == null) return;
        Settings.forController(trigger, target);
        controller = menu.controller;
        data.context(target, controller, trigger);
        TerminalWalk plan = new TerminalWalk(w, true);
        if (Settings.read(trigger, Option.MODE) < 2) plan.flip = Settings.flip(trigger);
        subject = target;
        parameters = trigger;
        model = data;
        lastPreviewFrame = 0;
        plan.enter(0L);
        drawing = true;
        try {
            target.construct(trigger, true);
        } catch (RuntimeException ex) {
            clear();
            Logger.getLogger("gtterminal")
                .log(Level.WARNING, "Cannot preview this structure", ex);
        } finally {
            drawing = false;
            plan.leave();
        }
    }

    static void register() {
        NeiPanels.register();
        MinecraftForge.EVENT_BUS.register(new Hologram());
        FMLCommonHandler.instance()
            .bus()
            .register(new TerminalPreview());
    }

    static void clear() {
        model = null;
        nextBlock = null;
        marker = null;
        insideCell = false;
        subject = null;
        parameters = null;
        resetOverlay();
        pending.clear();
        controller = null;
        size = 0;
        drawing = false;
        if (!TemplateLibrary.armed()) Hologram.clear();
    }

    static <T> void enqueue(TerminalWalk.Part part, IStructureWalker<T> visitor) {
        pending.addLast(new Piece<T>(part, visitor));
        size += part.elements.length;
    }

    static void show(ItemStack stack, EntityPlayer p, World w, int x, int y, int z, int side) {
        clear();
        controller = w.getTileEntity(x, y, z);
        if (controller == null) return;
        TerminalWalk plan = new TerminalWalk(w, true);
        plan.enter(0L);
        if (Settings.read(stack, Option.MODE) < 2) plan.flip = Settings.flip(stack);
        try {
            ConstructableUtility.handle(stack, p, w, x, y, z, side);
        } finally {
            plan.leave();
        }
        if (pending.isEmpty()) {
            controller = null;
            return;
        }
        subject = BuildManager.resolve(controller, side);
        parameters = stack;
        overlayEnv = com.gtnewhorizon.structurelib.structure.AutoPlaceEnvironment
            .fromLegacy((test, simulate, n) -> java.util.Collections.emptyMap(), p, msg -> {});
        Hologram.reset(w);
    }

    /** Only called on the render thread while visiting this terminal's large hologram. */
    public static boolean capture(World w, int x, int y, int z, IIcon[] icons, short[] rgba) {
        if (!drawing || controller == null || w != controller.getWorldObj()) return false;
        if (model != null) {
            if (insideCell && nextBlock == StructureLibAPI.getBlockHint() && nextMeta >= 0 && nextMeta < 12) {
                if (marker == null) marker = new Marker(x, y, z, icons, rgba, nextMeta);
            } else if (marker != null) {
                // A chain's first choice was a numbered hatch hint. Only its own placement
                // alternatives may identify the real casing; do not infer it from a dot count.
                if (nextBlock != null && nextBlock != StructureLibAPI.getBlockHint()
                    && nextBlock != net.minecraft.init.Blocks.air
                    && x == marker.x
                    && y == marker.y
                    && z == marker.z) {
                    model.add(x, y, z, icons, rgba, nextBlock, nextMeta, true, marker.installed, false);
                    marker = null;
                }
            } else model.add(x, y, z, icons, rgba, nextBlock, nextMeta, false, false, false);
            nextBlock = null;
            return true;
        }
        if (projectedElement != null
            && ((nextBlock == StructureLibAPI.getBlockHint() && nextMeta >= 0 && nextMeta <= 12)
                || (nextBlock == null && PreviewMaterial.hint(icons)))) {
            if (!overlaySamples.containsKey(projectedElement)) {
                ItemStack item = PreviewMaterial.sample(subject, projectedElement, w, x, y, z, parameters, overlayEnv);
                overlaySamples.put(projectedElement, PreviewMaterial.icons(item));
                overlayColors.put(projectedElement, PreviewMaterial.tint(item));
            }
            IIcon[] faces = overlaySamples.get(projectedElement);
            if (faces != null) {
                icons = faces;
                rgba = overlayColors.get(projectedElement);
            }
        }
        nextBlock = null;
        Hologram.add(w, x, y, z, icons, rgba);
        return true;
    }

    private int heldShifts;

    @SubscribeEvent
    public void key(cpw.mods.fml.common.gameevent.InputEvent.KeyInputEvent event) {
        boolean down = org.lwjgl.input.Keyboard.getEventKeyState();
        int key = org.lwjgl.input.Keyboard.getEventKey();
        int bit = key == org.lwjgl.input.Keyboard.KEY_LSHIFT ? 1 : key == org.lwjgl.input.Keyboard.KEY_RSHIFT ? 2 : 0;
        if (bit != 0) heldShifts = down ? (heldShifts | bit) : (heldShifts & ~bit);
        // A short Shift+R can begin and end within a frame. Respect the event order.
        if (key == org.lwjgl.input.Keyboard.KEY_R && down && !org.lwjgl.input.Keyboard.isRepeatEvent())
            TemplateLibrary.rotate(heldShifts != 0 || net.minecraft.client.gui.GuiScreen.isShiftKeyDown() ? -1 : 1);
    }

    @SubscribeEvent
    public void frame(TickEvent.RenderTickEvent event) {
        if (event.phase != TickEvent.Phase.START) return;
        if (!Minecraft.getMinecraft().inGameHasFocus || !net.minecraft.client.gui.GuiScreen.isShiftKeyDown())
            heldShifts = 0;
        SectionRefresh.frame();
        TemplateLibrary.frame();
        if (controller == null) return;
        World w = Minecraft.getMinecraft().theWorld;
        if (w == null || controller.getWorldObj() != w || controller.isInvalid()) {
            clear();
            return;
        }
        drawing = true;
        try {
            long now = System.nanoTime(), budget = 1400000L;
            // At low FPS a constant 1.4 ms per render frame starves giant
            // previews. Spend at most 1/8 of the last frame (bounded to 4 ms).
            // World overlays used while moving retain their original budget.
            if (model != null && size >= 16384) {
                if (lastPreviewFrame != 0) budget = Math.max(budget, Math.min(4000000L, (now - lastPreviewFrame) / 8));
                lastPreviewFrame = now;
            }
            process(w, now + budget);
            if (pending.isEmpty()) {
                if (model != null) {
                    model.finish();
                    model = null;
                    nextBlock = null;
                    subject = null;
                    parameters = null;
                } else {
                    Hologram.finish();
                    resetOverlay();
                }
                controller = null;
            }
        } catch (RuntimeException e) {
            clear();
            Logger.getLogger("gtterminal")
                .log(Level.WARNING, "Cancelled hologram", e);
        } finally {
            drawing = false;
        }
    }

    private static void process(World w, long end) {
        int processed = 0;
        while (!pending.isEmpty()) {
            Piece<?> piece = pending.peekFirst();
            if (piece.next(w)) pending.removeFirst();
            if ((++processed & 15) == 0 && System.nanoTime() >= end) return;
        }
    }

    private static final class Marker {

        final int x, y, z, meta;
        final IIcon[] icons;
        final short[] rgba;
        boolean installed;

        Marker(int x, int y, int z, IIcon[] icons, short[] rgba, int meta) {
            this.x = x;
            this.y = y;
            this.z = z;
            this.icons = icons;
            this.rgba = rgba;
            this.meta = meta;
        }
    }

    private static final class Piece<T> {

        final TerminalWalk.Cursor cursor;
        final IStructureWalker<T> visitor;

        Piece(TerminalWalk.Part part, IStructureWalker<T> visitor) {
            cursor = new TerminalWalk.Cursor(part);
            this.visitor = visitor;
        }

        @SuppressWarnings("unchecked")
        boolean next(World w) {
            if (cursor.index >= cursor.part.elements.length) return true;
            IStructureElement<T> element = (IStructureElement<T>) cursor.part.elements[cursor.index];
            if (!cursor.navigate(element)) {
                cursor.position();
                if (model == null) {
                    projectedElement = element;
                    try {
                        cursor.call(element, visitor, w);
                    } finally {
                        projectedElement = null;
                        nextBlock = null;
                    }
                } else {
                    insideCell = true;
                    model.mesh.element = element;
                    try {
                        cursor.call(element, visitor, w);
                        if (marker != null) resolveMarker(w, element);
                    } finally {
                        if (model != null) model.mesh.element = null;
                        insideCell = false;
                        marker = null;
                        nextBlock = null;
                    }
                }
                cursor.advance();
            }
            return cursor.index >= cursor.part.elements.length;
        }

        @SuppressWarnings("unchecked")
        private void resolveMarker(World w, IStructureElement<T> e) {
            Marker m = marker;
            boolean hatch = false;
            try {
                IStructureElement<T>[] options = e instanceof IStructureElementChain
                    ? ((IStructureElementChain<T>) e).fallbacks()
                    : null;
                IStructureElement<T> first = options != null && options.length > 0 ? options[0] : e;
                hatch = first.getClass()
                    .getName()
                    .startsWith("gregtech.api.util.HatchElementBuilder$");
                if (hatch && w.blockExists(m.x, m.y, m.z) && w.getTileEntity(m.x, m.y, m.z) != null)
                    m.installed = first.couldBeValid((T) subject, w, m.x, m.y, m.z, parameters);
                // Re-use the native hint walker so the context, trigger, facing and coordinates
                // are identical. No placement, getBlocksToPlace or stateful controller check.
                if (options != null)
                    for (int i = 1; i < options.length && marker != null; i++) cursor.call(options[i], visitor, w);
            } catch (RuntimeException | LinkageError unsupported) {/* Keep the original numbered marker. */}
            if (marker != null) model
                .add(m.x, m.y, m.z, m.icons, m.rgba, StructureLibAPI.getBlockHint(), m.meta, false, m.installed, hatch);
        }
    }
}
