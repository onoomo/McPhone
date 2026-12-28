package me.limesugar.gambler;

import org.bukkit.Material;
import org.bukkit.inventory.ItemStack;
import java.util.*;

/** 原版 Gambler 的物品估值表（ItemValues 移植，单位 Sitcoins） */
public final class ItemValues {
    private static final Map<String, Double> VALUES = new HashMap<>();
    private static final Map<String, Double> TAGS = new HashMap<>();
    static {
        VALUES.put("dirt", 2.0);
        VALUES.put("coarse_dirt", 2.0);
        VALUES.put("netherrack", 2.0);
        VALUES.put("snowball", 2.0);
        VALUES.put("wheat_seeds", 2.0);
        VALUES.put("beetroot_seeds", 2.0);
        VALUES.put("poisonous_potato", 2.0);
        VALUES.put("grass_block", 3.0);
        VALUES.put("podzol", 3.0);
        VALUES.put("mycelium", 3.0);
        VALUES.put("mud", 3.0);
        VALUES.put("sand", 3.0);
        VALUES.put("red_sand", 3.0);
        VALUES.put("gravel", 3.0);
        VALUES.put("cobblestone", 3.0);
        VALUES.put("cobbled_deepslate", 3.0);
        VALUES.put("deepslate", 3.0);
        VALUES.put("andesite", 3.0);
        VALUES.put("diorite", 3.0);
        VALUES.put("granite", 3.0);
        VALUES.put("tuff", 3.0);
        VALUES.put("blackstone", 3.0);
        VALUES.put("basalt", 3.0);
        VALUES.put("pointed_dripstone", 3.0);
        VALUES.put("bamboo", 3.0);
        VALUES.put("kelp", 3.0);
        VALUES.put("vine", 3.0);
        VALUES.put("glow_lichen", 3.0);
        VALUES.put("hanging_roots", 3.0);
        VALUES.put("rotten_flesh", 3.0);
        VALUES.put("melon_slice", 3.0);
        VALUES.put("sweet_berries", 3.0);
        VALUES.put("clay_ball", 4.0);
        VALUES.put("calcite", 4.0);
        VALUES.put("dripstone_block", 4.0);
        VALUES.put("soul_sand", 4.0);
        VALUES.put("soul_soil", 4.0);
        VALUES.put("end_stone", 4.0);
        VALUES.put("ice", 4.0);
        VALUES.put("lily_pad", 4.0);
        VALUES.put("brown_mushroom", 4.0);
        VALUES.put("red_mushroom", 4.0);
        VALUES.put("crimson_fungus", 4.0);
        VALUES.put("warped_fungus", 4.0);
        VALUES.put("big_dripleaf", 4.0);
        VALUES.put("small_dripleaf", 4.0);
        VALUES.put("azalea", 4.0);
        VALUES.put("feather", 4.0);
        VALUES.put("egg", 4.0);
        VALUES.put("wheat", 4.0);
        VALUES.put("carrot", 4.0);
        VALUES.put("potato", 4.0);
        VALUES.put("beetroot", 4.0);
        VALUES.put("glow_berries", 4.0);
        VALUES.put("cocoa_beans", 4.0);
        VALUES.put("cactus", 6.0);
        VALUES.put("sugar_cane", 6.0);
        VALUES.put("moss_block", 6.0);
        VALUES.put("sea_pickle", 6.0);
        VALUES.put("flint", 6.0);
        VALUES.put("string", 6.0);
        VALUES.put("rabbit_hide", 6.0);
        VALUES.put("sculk", 6.0);
        VALUES.put("pumpkin", 8.0);
        VALUES.put("nether_wart", 8.0);
        VALUES.put("spider_eye", 8.0);
        VALUES.put("bone", 8.0);
        VALUES.put("ink_sac", 8.0);
        VALUES.put("chicken", 8.0);
        VALUES.put("mutton", 8.0);
        VALUES.put("rabbit", 8.0);
        VALUES.put("cod", 8.0);
        VALUES.put("chorus_fruit", 10.0);
        VALUES.put("cobweb", 10.0);
        VALUES.put("magma_block", 10.0);
        VALUES.put("apple", 10.0);
        VALUES.put("beef", 10.0);
        VALUES.put("porkchop", 10.0);
        VALUES.put("salmon", 10.0);
        VALUES.put("prismarine_shard", 10.0);
        VALUES.put("honeycomb", 10.0);
        VALUES.put("leather", 12.0);
        VALUES.put("prismarine_crystals", 12.0);
        VALUES.put("tropical_fish", 12.0);
        VALUES.put("pufferfish", 12.0);
        VALUES.put("honey_bottle", 12.0);
        VALUES.put("spore_blossom", 12.0);
        VALUES.put("charcoal", 12.0);
        VALUES.put("coal", 15.0);
        VALUES.put("raw_copper", 15.0);
        VALUES.put("redstone", 16.0);
        VALUES.put("quartz", 16.0);
        VALUES.put("glowstone_dust", 16.0);
        VALUES.put("gunpowder", 16.0);
        VALUES.put("slime_ball", 16.0);
        VALUES.put("glow_ink_sac", 16.0);
        VALUES.put("copper_ingot", 20.0);
        VALUES.put("lapis_lazuli", 30.0);
        VALUES.put("amethyst_shard", 30.0);
        VALUES.put("armadillo_scute", 30.0);
        VALUES.put("phantom_membrane", 40.0);
        VALUES.put("rabbit_foot", 40.0);
        VALUES.put("experience_bottle", 40.0);
        VALUES.put("raw_iron", 48.0);
        VALUES.put("obsidian", 48.0);
        VALUES.put("crying_obsidian", 48.0);
        VALUES.put("iron_ingot", 50.0);
        VALUES.put("turtle_scute", 70.0);
        VALUES.put("nautilus_shell", 70.0);
        VALUES.put("skeleton_skull", 70.0);
        VALUES.put("zombie_head", 70.0);
        VALUES.put("creeper_head", 70.0);
        VALUES.put("piglin_head", 70.0);
        VALUES.put("goat_horn", 70.0);
        VALUES.put("sponge", 70.0);
        VALUES.put("wet_sponge", 70.0);
        VALUES.put("raw_gold", 80.0);
        VALUES.put("gold_ingot", 100.0);
        VALUES.put("breeze_rod", 100.0);
        VALUES.put("ghast_tear", 146.0);
        VALUES.put("saddle", 146.0);
        VALUES.put("name_tag", 146.0);
        VALUES.put("enchanted_book", 146.0);
        VALUES.put("echo_shard", 146.0);
        VALUES.put("dragon_breath", 146.0);
        VALUES.put("sniffer_egg", 146.0);
        VALUES.put("bell", 146.0);
        VALUES.put("water_bucket", 150.0);
        VALUES.put("milk_bucket", 150.0);
        VALUES.put("powder_snow_bucket", 150.0);
        VALUES.put("emerald", 160.0);
        VALUES.put("lava_bucket", 200.0);
        VALUES.put("blaze_rod", 250.0);
        VALUES.put("shulker_shell", 250.0);
        VALUES.put("ender_pearl", 300.0);
        VALUES.put("diamond", 500.0);
        VALUES.put("netherite_upgrade_smithing_template", 500.0);
        VALUES.put("heavy_core", 600.0);
        VALUES.put("heart_of_the_sea", 600.0);
        VALUES.put("totem_of_undying", 600.0);
        VALUES.put("wither_skeleton_skull", 600.0);
        VALUES.put("netherite_scrap", 800.0);
        VALUES.put("ancient_debris", 800.0);
        VALUES.put("trident", 1000.0);
        VALUES.put("dragon_head", 1500.0);
        VALUES.put("enchanted_golden_apple", 2000.0);
        VALUES.put("nether_star", 5000.0);
        VALUES.put("elytra", 5000.0);
        VALUES.put("dragon_egg", 1000.0);
        VALUES.put("resin_clump", 6.0);
        VALUES.put("carved_pumpkin", 12.0);
        VALUES.put("nether_quartz_ore", 36.0);
        TAGS.put("leaves", 2.0);
        TAGS.put("saplings", 3.0);
        TAGS.put("small_flowers", 3.0);
        TAGS.put("logs", 10.0);
        TAGS.put("wool", 10.0);
        TAGS.put("coal_ores", 15.0);
        TAGS.put("copper_ores", 40.0);
        TAGS.put("iron_ores", 68.0);
        TAGS.put("redstone_ores", 70.0);
        TAGS.put("gold_ores", 120.0);
        TAGS.put("lapis_ores", 150.0);
        TAGS.put("emerald_ores", 300.0);
        TAGS.put("diamond_ores", 300.0);
    }

    /** 取单件物品估值；未收录物品按 2 币计 */
    public static double value(ItemStack it) {
        if (it == null || it.getType() == Material.AIR) return 0;
        String k = it.getType().name().toLowerCase(Locale.US);
        Double v = VALUES.get(k);
        if (v != null) return v;
        if (k.endsWith("_leaves")) return TAGS.get("leaves");
        if (k.endsWith("_sapling")) return TAGS.get("saplings");
        if (k.endsWith("_log") || k.endsWith("_wood")) return TAGS.get("logs");
        if (k.endsWith("_wool")) return TAGS.get("wool");
        if (k.endsWith("_ore")) {
            for (String ore : List.of("diamond", "emerald", "lapis", "gold", "redstone", "iron", "copper", "coal"))
                if (k.contains(ore)) return TAGS.get(ore + "_ores");
            return 15.0;
        }
        if (k.contains("flower") || k.equals("dandelion") || k.equals("poppy") || k.equals("allium")
            || k.equals("azure_bluet") || k.equals("blue_orchid") || k.equals("cornflower")
            || k.equals("lily_of_the_valley") || k.equals("orange_tulip") || k.equals("pink_tulip")
            || k.equals("red_tulip") || k.equals("white_tulip") || k.equals("oxeye_daisy")) return TAGS.get("small_flowers");
        return 2.0;
    }

    /** 一组押注物品的总估值 */
    public static double total(ItemStack[] stacks) {
        double sum = 0;
        for (ItemStack it : stacks) if (it != null) sum += value(it) * it.getAmount();
        return sum;
    }
}
