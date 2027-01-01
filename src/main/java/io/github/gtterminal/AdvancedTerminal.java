package io.github.gtterminal;

import net.minecraft.init.Blocks;
import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;
import net.minecraftforge.oredict.ShapedOreRecipe;

import cpw.mods.fml.common.FMLCommonHandler;
import cpw.mods.fml.common.Mod;
import cpw.mods.fml.common.event.FMLInitializationEvent;
import cpw.mods.fml.common.event.FMLPostInitializationEvent;
import cpw.mods.fml.common.event.FMLPreInitializationEvent;
import cpw.mods.fml.common.event.FMLServerStoppedEvent;
import cpw.mods.fml.common.network.NetworkRegistry;
import cpw.mods.fml.common.registry.GameRegistry;

@Mod(
    modid = AdvancedTerminal.ID,
    name = "GregTech Ultimate Terminal",
    version = "0.6.10",
    acceptedMinecraftVersions = "[1.7.10]",
    dependencies = "required-after:structurelib@[1.4.47,);required-after:gregtech")
public final class AdvancedTerminal {

    public static final String ID = "gtterminal";
    @Mod.Instance(ID)
    public static AdvancedTerminal instance;
    static TerminalItem item, ultimate;
    static LegacyItem legacy;
    static final BuildManager BUILDS = new BuildManager();

    @Mod.EventHandler
    public void preInit(FMLPreInitializationEvent event) {
        if (event.getSide()
            .isClient()) InstalledArtwork.register(event.getModConfigurationDirectory());
        item = ultimate = new TerminalItem();
        legacy = new LegacyItem();
        GameRegistry.registerItem(ultimate, "ultimate_terminal");
        GameRegistry.registerItem(legacy, "advanced_terminal");
    }

    @Mod.EventHandler
    public void init(FMLInitializationEvent event) {
        WorkChunks.register(this);
        StockView.register();
        SectionNotice.register();
        FMLCommonHandler.instance()
            .bus()
            .register(BUILDS);
        if (event.getSide()
            .isClient()) {
            TerminalPreview.register();
            legacy.hide();
        }
        NetworkRegistry.INSTANCE.registerGuiHandler(this, new TerminalGuiHandler());
    }

    @Mod.EventHandler
    public void recipes(FMLPostInitializationEvent event) {
        GameRegistry.addRecipe(
            new ShapedOreRecipe(
                new ItemStack(item),
                "SGS",
                "PBP",
                "PWP",
                'S',
                "screwSteel",
                'G',
                Blocks.glass_pane,
                'P',
                "plateSteel",
                'B',
                Items.book,
                'W',
                "wireGt01Tin"));
    }

    @Mod.EventHandler
    public void stopped(FMLServerStoppedEvent event) {
        BUILDS.clear();
        StockView.clear();
        SectionNotice.clear();
    }
}
