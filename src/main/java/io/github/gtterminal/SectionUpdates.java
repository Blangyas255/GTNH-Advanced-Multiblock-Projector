package io.github.gtterminal;

import java.io.InputStream;
import java.lang.reflect.Field;
import java.util.List;
import java.util.Map;
import java.util.logging.Logger;

import net.minecraft.block.Block;
import net.minecraft.block.material.Material;
import net.minecraft.init.Blocks;
import net.minecraft.world.IWorldAccess;
import net.minecraft.world.World;
import net.minecraft.world.WorldManager;
import net.minecraft.world.WorldServer;
import net.minecraft.world.chunk.Chunk;
import net.minecraftforge.common.ForgeModContainer;

/**
 * Scoped to one commit of distinct ordinary cells. Forge sends a complete section after
 * clumpingThreshold changes in the same chunk. Forward every change until that point,
 * then still flag each new section. Never coalesce tile updates, neighbour events or
 * notifications for unrecognised IWorldAccess implementations.
 */
final class SectionUpdates {

    private static final Logger LOG = Logger.getLogger("gtterminal");
    private static final String FUTURE = "ganymedes01.etfuturum.world.EtFuturumWorldListener";
    private final World world;
    private final int threshold;
    private List<?> listeners;
    private WorldManager sender;
    private Object future;
    private Class<?> observer;
    private Field capturing, restoring;
    private int emptyObserverSets;
    private Map<?, ?> replacements;
    private final int[] sent = new int[1024], mask = new int[1024], keysX = new int[1024], keysZ = new int[1024];
    private int lastX, lastZ, skipped, skippedEt, called;
    private Chunk chunk;
    private Field pendingTiles;

    private SectionUpdates(World w) {
        world = w;
        threshold = Math.max(2, ForgeModContainer.clumpingThreshold);
        for (String name : new String[] { "addedTileEntityList", "field_147484_a" }) {
            try {
                Field field = World.class.getDeclaredField(name);
                field.setAccessible(true);
                if (field.get(w) instanceof List) pendingTiles = field;
                break;
            } catch (ReflectiveOperationException | RuntimeException ignored) {}
        }
    }

    private static Object read(Class<?> type, Object target, String... names) throws ReflectiveOperationException {
        for (String name : names) try {
            Field field = type.getDeclaredField(name);
            field.setAccessible(true);
            return field.get(target);
        } catch (NoSuchFieldException noMapping) {}
        throw new NoSuchFieldException(names[0]);
    }

    static SectionUpdates create(World w, int size) {
        if (size < 1024 || w.getClass() != WorldServer.class || Boolean.getBoolean("gtterminal.nativeUpdates"))
            return null;
        try {
            SectionUpdates a = new SectionUpdates(w);
            a.listeners = (List<?>) read(World.class, w, "worldAccesses", "field_73021_x");
            for (Object listener : a.listeners) {
                a.observeComputer(listener);
                if (listener.getClass() == WorldManager.class) {
                    if (a.sender != null) return null;
                    a.sender = (WorldManager) listener;
                }
                if (FUTURE.equals(
                    listener.getClass()
                        .getName())
                    && Known.matches(listener.getClass())) {
                    a.replacements = (Map<?, ?>) read(listener.getClass(), null, "replacements");
                    if (a.replacements != null) a.future = listener;
                    a.findObservers(listener.getClass());
                }
            }
            return a.sender == null ? null : a;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError incompatible) {
            return null;
        }
    }

    private static final String COMPUTER = "li.cil.oc.common.event.BlockChangeHandler$";
    private Object computer;
    private java.lang.invoke.MethodHandle emptyRegistry;
    private int idle;

    private void observeComputer(Object listener) {
        // In this build markBlockForUpdate only constructs a position and iterates
        // one final WeakHashMap. Keep the registry itself, NEVER an emptiness result.
        Class<?> impl = listener.getClass();
        if (!impl.getName()
            .equals(COMPUTER + "Listener") || Boolean.getBoolean("gtterminal.nativeIdleListeners")) return;
        if (!Known
            .matches(impl, COMPUTER + "Listener", "32da44c071d6e88dd7c44182aa1f56c9d34483b41b8734165ce29b74c6714bd5")
            || !Known.matches(impl, COMPUTER, "b82f0c0f6066eb8425567aaac3a76bf0036b18656d1a35f9d23d00c20381d6b8")
            || !Known.matches(
                impl,
                "li.cil.oc.util.BlockPosition$",
                "35dfb51dc60af2128e4e71f7399e35d92d38f8d2af6a9c6a75ae3c32f36b5287"))
            return;
        try {
            emptyRegistry = registryState(impl.getClassLoader());
            if (emptyRegistry != null) computer = listener;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError incompatible) {
            computer = null;
        }
    }

    static java.lang.invoke.MethodHandle registryState(ClassLoader loader) throws ReflectiveOperationException {
        Class<?> module = Class.forName(COMPUTER, false, loader);
        Object instance = module.getField("MODULE$")
            .get(null);
        String name = "li$cil$oc$common$event$BlockChangeHandler$$changeListeners";
        Field field = module.getDeclaredField(name);
        if (!java.lang.reflect.Modifier.isFinal(field.getModifiers())) return null;
        Object registry = module.getMethod(name)
            .invoke(instance);
        if (registry == null || !registry.getClass()
            .getName()
            .equals("scala.collection.mutable.WeakHashMap")) return null;
        return java.lang.invoke.MethodHandles.publicLookup()
            .findVirtual(registry.getClass(), "isEmpty", java.lang.invoke.MethodType.methodType(boolean.class))
            .bindTo(registry);
    }

    private boolean idleNow() {
        try {
            return (boolean) emptyRegistry.invokeExact();
        } catch (Throwable incompatible) {
            if (incompatible instanceof VirtualMachineError) throw (VirtualMachineError) incompatible;
            if (incompatible instanceof ThreadDeath) throw (ThreadDeath) incompatible;
            computer = null;
            return false;
        }
    }

    private static final class Known {

        private static Class<?> tested;
        private static boolean known;

        // The empty-work check below is specific to the 2.9.3 Et Futurum listener.
        // With any other implementation, give the listener all original invocations.
        static boolean matches(Class<?> type) {
            if (tested == type) return known;
            known = false;
            tested = type;
            known = matches(type, FUTURE, "36e95a3b0ab294c5173fdd7d68da4b3f7597fc7963c03a8a4f6073efa30c53ee")
                && matches(
                    type,
                    "ganymedes01.etfuturum.blocks.BlockBubbleColumn",
                    "bfd152b1ab24148ff14e6074ee2439976286527644f1db55ac3177561c833f61");
            return known;
        }

        private static boolean matches(Class<?> type, String name, String expected) {
            try (InputStream in = type.getResourceAsStream("/" + name.replace('.', '/') + ".class")) {
                if (in == null) return false;
                java.security.MessageDigest digest = java.security.MessageDigest.getInstance("SHA-256");
                byte[] buffer = new byte[4096];
                int n;
                while ((n = in.read(buffer)) > 0) digest.update(buffer, 0, n);
                StringBuilder s = new StringBuilder();
                for (byte b : digest.digest()) s.append(
                    Integer.toHexString(256 + (b & 255))
                        .substring(1));
                return expected.equals(s.toString());
            } catch (Exception | LinkageError unavailable) {
                return false;
            }
        }
    }

    // The matching Et Futurum implementation checks each of the six neighbours as
    // a possible substrate. Only a vanilla water block just ABOVE it can be changed.
    // Never elide the listener near water, a conversion target or a lava source.
    private static boolean water(Block b) {
        return b == Blocks.water || b == Blocks.flowing_water;
    }

    private boolean edge(int x, int y, int z) {
        return world.blockExists(x, y, z) && !water(world.getBlock(x, y, z));
    }

    // For an ordinary single-tick group retain just the current live chunk reference.
    // Do not cache a block, metadata value, tile, or permission across Forge calls.
    private boolean at(int x, int y, int z) {
        int cx = x >> 4, cz = z >> 4;
        if (chunk == null || lastX != cx || lastZ != cz || !chunk.isChunkLoaded) {
            if (!world.blockExists(x, y, z)) return false;
            chunk = world.getChunkFromBlockCoords(x, z);
            lastX = cx;
            lastZ = cz;
            if (chunk == null || !chunk.isChunkLoaded) return false;
        }
        return true;
    }

    // WorldServer checks its pending tile list as well as the chunk. Only
    // reuse the current chunk when that list is empty at this particular read.
    // The chunk accessor still handles invalid tiles and lazy tile creation.
    private boolean noTile(int x, int y, int z) {
        if (pendingTiles != null && chunk.getClass() == Chunk.class) {
            try {
                Object pending = pendingTiles.get(world);
                if (pending instanceof List && ((List<?>) pending).isEmpty())
                    return chunk.func_150806_e(x & 15, y, z & 15) == null;
            } catch (IllegalAccessException ignored) {
                pendingTiles = null;
            }
        }
        return world.getTileEntity(x, y, z) == null;
    }

    boolean clear(int x, int y, int z) {
        return y >= 0 && y < 256 && at(x, y, z) && chunk.getBlock(x & 15, y, z & 15) == Blocks.air && noTile(x, y, z);
    }

    boolean ordinary(int x, int y, int z, Block expected, int meta) {
        if (y < 0 || y > 255 || !at(x, y, z)) return false;
        int a = x & 15, b = z & 15;
        return chunk.getBlock(a, y, b) == expected && chunk.getBlockMetadata(a, y, b) == meta && noTile(x, y, z);
    }

    // Et Futurum 2.6.68 checks all six neighbours for IBlockObserver when a
    // no-notify setBlock is followed by a separate native neighbour update.
    // Flag 16 omits only that first observer search. Use it solely on interior
    // ordinary cells when *none* of those six live blocks implement the API.
    // Unknown versions, observers, edges, snapshots and TEs keep flags=0.
    private void findObservers(Class<?> type) {
        if (Boolean.getBoolean("gtterminal.nativeObservers")) return;
        String api = "ganymedes01.etfuturum.blocks.IBlockObserver";
        try {
            if (!Known.matches(
                type,
                "ganymedes01.etfuturum.mixins.early.observer.MixinWorld",
                "5966df4b3c59ff17e665ed22bf3d8e3ce7b31e4dd65e837e78af8d7ce6b7af34")
                || !Known.matches(type, api, "82ab2355b2a2b472c80bca9661726ddac2904a3bb9012e5f7ae9a8a78e1b6d06"))
                return;
            capturing = World.class.getField("captureBlockSnapshots");
            restoring = World.class.getField("restoringBlockSnapshots");
            if (capturing.getType() == boolean.class && restoring.getType() == boolean.class)
                observer = Class.forName(api, false, type.getClassLoader());
        } catch (ReflectiveOperationException | RuntimeException | LinkageError unknown) {
            observer = null;
        }
    }

    int flags(int x, int y, int z) {
        Class<?> api = observer;
        int a = x & 15, b = z & 15;
        if (api == null || a == 0 || a == 15 || b == 0 || b == 15 || y < 1 || y > 254 || !at(x, y, z)) return 0;
        try {
            if (capturing.getBoolean(world) || restoring.getBoolean(world)) return 0;
        } catch (IllegalAccessException | RuntimeException unsupported) {
            observer = null;
            return 0;
        }
        if (api.isInstance(chunk.getBlock(a - 1, y, b)) || api.isInstance(chunk.getBlock(a + 1, y, b))
            || api.isInstance(chunk.getBlock(a, y, b - 1))
            || api.isInstance(chunk.getBlock(a, y, b + 1))
            || api.isInstance(chunk.getBlock(a, y - 1, b))
            || api.isInstance(chunk.getBlock(a, y + 1, b))) return 0;
        emptyObserverSets++;
        return 16;
    }

    private boolean inert(int x, int y, int z) {
        if (y <= 0 || y >= 254 || !at(x, y, z)) return false;
        int a = x & 15, b = z & 15;
        Block here = chunk.getBlock(a, y, b);
        if (here.getMaterial() == Material.lava || water(here) || replacements.containsKey(here)) return false;
        return !water(chunk.getBlock(a, y + 2, b))
            && (a > 0 ? !water(chunk.getBlock(a - 1, y + 1, b)) : edge(x - 1, y + 1, z))
            && (a < 15 ? !water(chunk.getBlock(a + 1, y + 1, b)) : edge(x + 1, y + 1, z))
            && (b > 0 ? !water(chunk.getBlock(a, y + 1, b - 1)) : edge(x, y + 1, z - 1))
            && (b < 15 ? !water(chunk.getBlock(a, y + 1, b + 1)) : edge(x, y + 1, z + 1));
    }

    private boolean covered(int x, int y, int z) {
        int cx = x >> 4, cz = z >> 4, i = (cx & 31) | ((cz & 31) << 5), bit = 1 << (y >> 4);
        if (cx != keysX[i] || cz != keysZ[i]) {
            keysX[i] = cx;
            keysZ[i] = cz;
            sent[i] = 0;
            mask[i] = 0;
        }
        if (sent[i] >= threshold && (mask[i] & bit) != 0) return true;
        sent[i]++;
        mask[i] |= bit;
        return false;
    }

    void mark(int x, int y, int z) {
        called++;
        for (int i = 0; i < listeners.size(); i++) {
            IWorldAccess listener = (IWorldAccess) listeners.get(i);
            if (listener == sender && covered(x, y, z)) {
                skipped++;
                continue;
            }
            if (listener == computer && idleNow()) {
                idle++;
                continue;
            }
            if (listener == future) {
                try {
                    if (inert(x, y, z)) {
                        skippedEt++;
                        continue;
                    }
                } catch (RuntimeException | LinkageError unknown) {
                    future = null;
                }
            }
            listener.markBlockForUpdate(x, y, z);
        }
    }

    void publish() {
        if (called >= 1024) SectionNotice.afterCommit((WorldServer) world, keysX, keysZ, mask);
    }

    void report() {
        publish();
        LOG.info(
            "Block updates=" + called
                + " covered by section packets="
                + skipped
                + " inert Et Futurum checks="
                + skippedEt
                + " empty OpenComputers checks="
                + idle
                + " no adjacent observers="
                + emptyObserverSets);
    }
}
