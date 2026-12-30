package me.limesugar.randommine;

import org.bukkit.ChatColor;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.inventory.ItemStack;

import java.util.*;

/**
 * 单档矿场：区域、矿物池、模式与重置逻辑。
 * 三种模式：RANDOM 随机分布 / FIXED 指定一种矿物 / ROTATE 每隔一段时间刷新一种矿物。
 */
public class Mine {

    public enum Mode {
        RANDOM, FIXED, ROTATE;

        public String cn() {
            switch (this) {
                case RANDOM: return "随机分布";
                case FIXED: return "指定矿物";
                default: return "定时轮换";
            }
        }

        public static Mode parse(String s) {
            if (s == null) return RANDOM;
            String t = s.trim().toUpperCase(Locale.ROOT);
            if (t.equals("FIXED") || t.equals("ONE") || t.equals("指定") || t.equals("单一")) return FIXED;
            if (t.equals("ROTATE") || t.equals("CYCLE") || t.equals("轮换") || t.equals("刷新一种")) return ROTATE;
            return RANDOM;
        }
    }

    public static final Set<Material> ALL_ORES = new LinkedHashSet<>(Arrays.asList(
            Material.COAL_ORE, Material.DEEPSLATE_COAL_ORE,
            Material.COPPER_ORE, Material.DEEPSLATE_COPPER_ORE,
            Material.IRON_ORE, Material.DEEPSLATE_IRON_ORE,
            Material.GOLD_ORE, Material.DEEPSLATE_GOLD_ORE,
            Material.REDSTONE_ORE, Material.DEEPSLATE_REDSTONE_ORE,
            Material.LAPIS_ORE, Material.DEEPSLATE_LAPIS_ORE,
            Material.DIAMOND_ORE, Material.DEEPSLATE_DIAMOND_ORE,
            Material.EMERALD_ORE, Material.DEEPSLATE_EMERALD_ORE,
            Material.AMETHYST_BLOCK, Material.BUDDING_AMETHYST,
            Material.NETHER_QUARTZ_ORE, Material.NETHER_GOLD_ORE,
            Material.ANCIENT_DEBRIS, Material.GLOWSTONE,
            Material.CRYING_OBSIDIAN, Material.OBSIDIAN,
            Material.DIAMOND_BLOCK, Material.EMERALD_BLOCK,
            Material.GOLD_BLOCK, Material.IRON_BLOCK, Material.COPPER_BLOCK
    ));

    /** 商店实际收购的矿物（挖矿掉落物，玩家背包里真正能拿到的物品） */
    public static final Set<Material> ALL_MINERALS = new LinkedHashSet<>(Arrays.asList(
            Material.COAL, Material.RAW_COPPER, Material.RAW_IRON, Material.RAW_GOLD,
            Material.REDSTONE, Material.LAPIS_LAZULI, Material.QUARTZ, Material.GOLD_NUGGET,
            Material.DIAMOND, Material.EMERALD, Material.GLOWSTONE_DUST, Material.AMETHYST_SHARD,
            Material.ANCIENT_DEBRIS, Material.OBSIDIAN, Material.CRYING_OBSIDIAN,
            Material.AMETHYST_BLOCK, Material.COPPER_BLOCK, Material.IRON_BLOCK,
            Material.GOLD_BLOCK, Material.DIAMOND_BLOCK, Material.EMERALD_BLOCK
    ));

    /** 矿石方块 → 挖掉后实际掉落的矿物；已是矿物则返回自身 */
    public static Material toMineral(Material ore) {
        if (ore == null) return null;
        if (ALL_MINERALS.contains(ore)) return ore;
        switch (ore) {
            case COAL_ORE: case DEEPSLATE_COAL_ORE: return Material.COAL;
            case COPPER_ORE: case DEEPSLATE_COPPER_ORE: return Material.RAW_COPPER;
            case IRON_ORE: case DEEPSLATE_IRON_ORE: return Material.RAW_IRON;
            case GOLD_ORE: case DEEPSLATE_GOLD_ORE: return Material.RAW_GOLD;
            case REDSTONE_ORE: case DEEPSLATE_REDSTONE_ORE: return Material.REDSTONE;
            case LAPIS_ORE: case DEEPSLATE_LAPIS_ORE: return Material.LAPIS_LAZULI;
            case DIAMOND_ORE: case DEEPSLATE_DIAMOND_ORE: return Material.DIAMOND;
            case EMERALD_ORE: case DEEPSLATE_EMERALD_ORE: return Material.EMERALD;
            case NETHER_QUARTZ_ORE: return Material.QUARTZ;
            case NETHER_GOLD_ORE: return Material.GOLD_NUGGET;
            case GLOWSTONE: return Material.GLOWSTONE_DUST;
            case BUDDING_AMETHYST: return Material.AMETHYST_SHARD;
            default: return null;
        }
    }

    public int id;
    public String name;
    public String world;
    public int minX, minY, minZ, maxX, maxY, maxZ;
    public Material base = Material.STONE;
    public double density = 0.15;
    public Mode mode = Mode.RANDOM;
    public Material fixedOre = Material.DIAMOND_ORE;
    public int rotateSeconds = 180;
    public int autoResetSeconds = 600;
    public boolean enabled = true;
    public LinkedHashMap<Material, Integer> pool = new LinkedHashMap<>();

    public long lastReset = 0L;
    public long nextRotate = 0L;
    public Material currentOre = null;
    public int rotateIndex = -1;

    /** 临时：玩家传送前的位置 */
    public static final Map<java.util.UUID, Location> BACK = new HashMap<>();

    public Mine(int id) {
        this.id = id;
    }

    public static Mine defaults(int id) {
        Mine m = new Mine(id);
        // 6 档 = 6 种递增的矿场尺寸（小型 → 大型）
        int[] sizes = {8, 12, 16, 20, 24, 30};
        int[] heights = {5, 6, 7, 8, 9, 10};
        String[] names = {
                "一档 · 小型矿场 (煤铁铜)",
                "二档 · 中小型矿场 (金红石)",
                "三档 · 中型矿场 (钻绿宝石)",
                "四档 · 中大型矿场 (下界矿)",
                "五档 · 大型矿场 (富集矿)",
                "六档 · 巨型矿场 (传说宝藏)"
        };
        m.name = names[id - 1];
        m.world = "gambler";
        int width = sizes[id - 1];
        int halfZ = width / 2;
        int x0 = 48;
        for (int i = 1; i < id; i++) x0 += sizes[i - 1] + 6;
        m.minX = x0; m.maxX = x0 + width - 1;
        m.minY = 22; m.maxY = 22 + heights[id - 1] - 1;
        m.minZ = -halfZ; m.maxZ = halfZ - 1;
        m.base = id <= 2 ? Material.STONE : (id <= 5 ? Material.DEEPSLATE : Material.BASALT);
        m.density = new double[]{0.16, 0.14, 0.11, 0.09, 0.09, 0.07}[id - 1];
        m.mode = Mode.RANDOM;
        m.fixedOre = Material.DIAMOND_ORE;
        m.rotateSeconds = 180;
        m.autoResetSeconds = new int[]{600, 900, 1200, 1800, 2400, 3600}[id - 1];
        m.enabled = true;
        switch (id) {
            case 1:
                m.addPool(Material.COAL_ORE, 30); m.addPool(Material.DEEPSLATE_COAL_ORE, 10);
                m.addPool(Material.COPPER_ORE, 25); m.addPool(Material.DEEPSLATE_COPPER_ORE, 10);
                m.addPool(Material.IRON_ORE, 20); m.addPool(Material.DEEPSLATE_IRON_ORE, 5);
                break;
            case 2:
                m.addPool(Material.GOLD_ORE, 22); m.addPool(Material.DEEPSLATE_GOLD_ORE, 10);
                m.addPool(Material.REDSTONE_ORE, 28); m.addPool(Material.DEEPSLATE_REDSTONE_ORE, 12);
                m.addPool(Material.LAPIS_ORE, 20); m.addPool(Material.DEEPSLATE_LAPIS_ORE, 8);
                break;
            case 3:
                m.addPool(Material.DIAMOND_ORE, 30); m.addPool(Material.DEEPSLATE_DIAMOND_ORE, 24);
                m.addPool(Material.EMERALD_ORE, 20); m.addPool(Material.DEEPSLATE_EMERALD_ORE, 16);
                m.addPool(Material.AMETHYST_BLOCK, 8); m.addPool(Material.BUDDING_AMETHYST, 2);
                break;
            case 4:
                m.addPool(Material.NETHER_QUARTZ_ORE, 35); m.addPool(Material.NETHER_GOLD_ORE, 30);
                m.addPool(Material.GLOWSTONE, 15); m.addPool(Material.ANCIENT_DEBRIS, 6);
                m.addPool(Material.CRYING_OBSIDIAN, 8); m.addPool(Material.OBSIDIAN, 6);
                break;
            case 5:
                m.addPool(Material.DEEPSLATE_DIAMOND_ORE, 26); m.addPool(Material.DEEPSLATE_EMERALD_ORE, 22);
                m.addPool(Material.DEEPSLATE_GOLD_ORE, 20); m.addPool(Material.DIAMOND_BLOCK, 10);
                m.addPool(Material.EMERALD_BLOCK, 10); m.addPool(Material.ANCIENT_DEBRIS, 8);
                m.addPool(Material.GOLD_BLOCK, 4);
                break;
            default:
                m.addPool(Material.ANCIENT_DEBRIS, 30); m.addPool(Material.DIAMOND_BLOCK, 22);
                m.addPool(Material.EMERALD_BLOCK, 20); m.addPool(Material.CRYING_OBSIDIAN, 10);
                m.addPool(Material.AMETHYST_BLOCK, 8); m.addPool(Material.BUDDING_AMETHYST, 5);
                m.addPool(Material.GOLD_BLOCK, 5);
                break;
        }
        m.currentOre = m.pool.keySet().iterator().next();
        return m;
    }

    private void addPool(Material mat, int weight) {
        pool.put(mat, weight);
    }

    /** 「全部矿物」的分层默认权重：常见矿多、稀有矿与宝藏块少 */
    public static int defaultWeight(Material mat) {
        if (mat == Material.COAL_ORE || mat == Material.DEEPSLATE_COAL_ORE
                || mat == Material.COPPER_ORE || mat == Material.DEEPSLATE_COPPER_ORE
                || mat == Material.IRON_ORE || mat == Material.DEEPSLATE_IRON_ORE) return 20;
        if (mat == Material.GOLD_ORE || mat == Material.DEEPSLATE_GOLD_ORE
                || mat == Material.REDSTONE_ORE || mat == Material.DEEPSLATE_REDSTONE_ORE
                || mat == Material.LAPIS_ORE || mat == Material.DEEPSLATE_LAPIS_ORE
                || mat == Material.NETHER_QUARTZ_ORE || mat == Material.NETHER_GOLD_ORE
                || mat == Material.GLOWSTONE) return 14;
        if (mat == Material.DIAMOND_ORE || mat == Material.DEEPSLATE_DIAMOND_ORE
                || mat == Material.EMERALD_ORE || mat == Material.DEEPSLATE_EMERALD_ORE
                || mat == Material.AMETHYST_BLOCK || mat == Material.OBSIDIAN
                || mat == Material.CRYING_OBSIDIAN) return 9;
        if (mat == Material.BUDDING_AMETHYST) return 4;
        return 5; // 远古残骸、各类矿物块
    }

    /** 把全部 29 种矿物加入本档随机池 */
    public void allOres() {
        pool.clear();
        for (Material mat : ALL_ORES) pool.put(mat, defaultWeight(mat));
    }

    /** 恢复本档默认矿物池 */
    public void defaultPool() {
        Mine def = defaults(id);
        pool.clear();
        pool.putAll(def.pool);
    }

    /** 切换某矿物是否在本档随机池中，返回切换后的状态；至少保留 1 种 */
    public boolean togglePool(Material mat) {
        if (pool.containsKey(mat)) {
            if (pool.size() <= 1) return true;
            pool.remove(mat);
            return false;
        }
        pool.put(mat, defaultWeight(mat));
        return true;
    }

    /** 设置随机池中某矿物的权重，weight <= 0 表示移出（至少保留 1 种） */
    public boolean setPoolOre(Material mat, int weight) {
        if (weight <= 0) {
            if (pool.size() <= 1) return false;
            pool.remove(mat);
            return false;
        }
        pool.put(mat, weight);
        return true;
    }

    public void load(ConfigurationSection s) {
        if (s == null) return;
        name = s.getString("name", name);
        world = s.getString("world", world);
        List<Integer> min = s.getIntegerList("min");
        List<Integer> max = s.getIntegerList("max");
        if (min.size() >= 3 && max.size() >= 3) {
            minX = min.get(0); minY = min.get(1); minZ = min.get(2);
            maxX = max.get(0); maxY = max.get(1); maxZ = max.get(2);
        }
        base = parseMaterial(s.getString("base"), Material.STONE);
        density = Math.max(0.01, Math.min(0.8, s.getDouble("density", density)));
        mode = Mode.parse(s.getString("mode"));
        fixedOre = parseMaterial(s.getString("fixed-ore"), Material.DIAMOND_ORE);
        rotateSeconds = Math.max(10, s.getInt("rotate-seconds", rotateSeconds));
        autoResetSeconds = Math.max(0, s.getInt("auto-reset-seconds", autoResetSeconds));
        lastReset = s.getLong("last-reset", 0L);
        nextRotate = s.getLong("next-rotate", 0L);
        enabled = s.getBoolean("enabled", true);
        pool.clear();
        ConfigurationSection ps = s.getConfigurationSection("pool");
        if (ps != null) {
            for (String key : ps.getKeys(false)) {
                Material mat = parseMaterial(key, null);
                if (mat != null && mat.isBlock() && !mat.isLegacy()) {
                    pool.put(mat, Math.max(1, ps.getInt(key, 10)));
                }
            }
        }
        if (pool.isEmpty()) pool.put(Material.COAL_ORE, 10);
        if (!pool.containsKey(currentOre)) currentOre = pool.keySet().iterator().next();
    }

    public void save(ConfigurationSection s) {
        s.set("name", name);
        s.set("world", world);
        s.set("min", Arrays.asList(minX, minY, minZ));
        s.set("max", Arrays.asList(maxX, maxY, maxZ));
        s.set("base", base.name());
        s.set("density", density);
        s.set("mode", mode.name());
        s.set("fixed-ore", fixedOre.name());
        s.set("rotate-seconds", rotateSeconds);
        s.set("auto-reset-seconds", autoResetSeconds);
        s.set("last-reset", lastReset);
        s.set("next-rotate", nextRotate);
        s.set("enabled", enabled);
        s.set("pool", null);
        for (Map.Entry<Material, Integer> e : pool.entrySet()) {
            s.set("pool." + e.getKey().name(), e.getValue());
        }
    }

    public static Material parseMaterial(String raw, Material fallback) {
        if (raw == null || raw.isBlank()) return fallback;
        String s = raw.trim().toUpperCase(Locale.ROOT).replace('-', '_').replace(' ', '_');
        Material m = Material.matchMaterial(s);
        if (m != null && m.isBlock() && !m.isLegacy()) return m;
        String cn = raw.trim();
        switch (cn) {
            case "coal": case "煤": case "煤矿": return Material.COAL_ORE;
            case "iron": case "铁": case "铁矿": return Material.IRON_ORE;
            case "copper": case "铜": case "铜矿": return Material.COPPER_ORE;
            case "gold": case "金": case "金矿": return Material.GOLD_ORE;
            case "redstone": case "红石": return Material.REDSTONE_ORE;
            case "lapis": case "青金石": return Material.LAPIS_ORE;
            case "diamond": case "钻石": return Material.DIAMOND_ORE;
            case "emerald": case "绿宝石": return Material.EMERALD_ORE;
            case "quartz": case "石英": return Material.NETHER_QUARTZ_ORE;
            case "ancient_debris": case "ancientdebris": case "远古残骸": case "下界合金碎片": return Material.ANCIENT_DEBRIS;
            case "紫水晶": return Material.AMETHYST_BLOCK;
            case "下界金": return Material.NETHER_GOLD_ORE;
            case "荧石": return Material.GLOWSTONE;
            case "哭泣黑曜石": return Material.CRYING_OBSIDIAN;
            case "黑曜石": return Material.OBSIDIAN;
            case "钻石块": return Material.DIAMOND_BLOCK;
            case "绿宝石块": return Material.EMERALD_BLOCK;
            case "金块": return Material.GOLD_BLOCK;
            case "深板岩煤": return Material.DEEPSLATE_COAL_ORE;
            case "深板岩铁": return Material.DEEPSLATE_IRON_ORE;
            case "深板岩铜": return Material.DEEPSLATE_COPPER_ORE;
            case "深板岩金": return Material.DEEPSLATE_GOLD_ORE;
            case "深板岩红石": return Material.DEEPSLATE_REDSTONE_ORE;
            case "深板岩青金石": return Material.DEEPSLATE_LAPIS_ORE;
            case "深板岩钻石": return Material.DEEPSLATE_DIAMOND_ORE;
            case "深板岩绿宝石": return Material.DEEPSLATE_EMERALD_ORE;
            default: return fallback;
        }
    }

    /** 解析商店收购的矿物（支持矿物中文名、矿石方块名、英文 ID） */
    public static Material parseMineral(String raw, Material fallback) {
        if (raw == null || raw.isBlank()) return fallback;
        Material ore = parseMaterial(raw, null);
        if (ore != null) {
            Material m = toMineral(ore);
            if (m != null) return m;
            if (ALL_MINERALS.contains(ore)) return ore;
        }
        String s = raw.trim().toUpperCase(Locale.ROOT).replace('-', '_').replace(' ', '_');
        Material m = Material.matchMaterial(s);
        if (m != null && ALL_MINERALS.contains(m)) return m;
        String cn = raw.trim();
        switch (cn) {
            case "煤": case "煤炭": case "煤矿": return Material.COAL;
            case "粗铜": case "铜": return Material.RAW_COPPER;
            case "粗铁": case "铁": return Material.RAW_IRON;
            case "粗金": case "金": return Material.RAW_GOLD;
            case "红石粉": case "红石": return Material.REDSTONE;
            case "青金石": return Material.LAPIS_LAZULI;
            case "钻石": return Material.DIAMOND;
            case "绿宝石": return Material.EMERALD;
            case "下界石英": case "石英": return Material.QUARTZ;
            case "金粒": return Material.GOLD_NUGGET;
            case "荧石粉": return Material.GLOWSTONE_DUST;
            case "紫水晶碎片": return Material.AMETHYST_SHARD;
            default: return fallback;
        }
    }

    public static String cnName(Material m) {
        if (m == null) return "无";
        switch (m) {
            case COAL_ORE: return "煤矿石";
            case DEEPSLATE_COAL_ORE: return "深板岩煤矿石";
            case COPPER_ORE: return "铜矿石";
            case DEEPSLATE_COPPER_ORE: return "深板岩铜矿石";
            case IRON_ORE: return "铁矿石";
            case DEEPSLATE_IRON_ORE: return "深板岩铁矿石";
            case GOLD_ORE: return "金矿石";
            case DEEPSLATE_GOLD_ORE: return "深板岩金矿石";
            case REDSTONE_ORE: return "红石矿石";
            case DEEPSLATE_REDSTONE_ORE: return "深板岩红石矿石";
            case LAPIS_ORE: return "青金石矿石";
            case DEEPSLATE_LAPIS_ORE: return "深板岩青金石矿石";
            case DIAMOND_ORE: return "钻石矿石";
            case DEEPSLATE_DIAMOND_ORE: return "深板岩钻石矿石";
            case EMERALD_ORE: return "绿宝石矿石";
            case DEEPSLATE_EMERALD_ORE: return "深板岩绿宝石矿石";
            case AMETHYST_BLOCK: return "紫水晶块";
            case BUDDING_AMETHYST: return "紫水晶母岩";
            case NETHER_QUARTZ_ORE: return "下界石英矿石";
            case NETHER_GOLD_ORE: return "下界金矿石";
            case ANCIENT_DEBRIS: return "远古残骸";
            case GLOWSTONE: return "荧石";
            case CRYING_OBSIDIAN: return "哭泣的黑曜石";
            case OBSIDIAN: return "黑曜石";
            case DIAMOND_BLOCK: return "钻石块";
            case EMERALD_BLOCK: return "绿宝石块";
            case GOLD_BLOCK: return "金块";
            case IRON_BLOCK: return "铁块";
            case COPPER_BLOCK: return "铜块";
            case COAL: return "煤";
            case RAW_COPPER: return "粗铜";
            case RAW_IRON: return "粗铁";
            case RAW_GOLD: return "粗金";
            case REDSTONE: return "红石粉";
            case LAPIS_LAZULI: return "青金石";
            case QUARTZ: return "下界石英";
            case GOLD_NUGGET: return "金粒";
            case DIAMOND: return "钻石";
            case EMERALD: return "绿宝石";
            case GLOWSTONE_DUST: return "荧石粉";
            case AMETHYST_SHARD: return "紫水晶碎片";
            case STICK: return "木棍";
            case GOLDEN_AXE: return "金斧";
            case COBBLESTONE: return "圆石";
            case STONE: return "石头";
            case DEEPSLATE: return "深板岩";
            case BASALT: return "玄武岩";
            case NETHERRACK: return "下界岩";
            case TUFF: return "凝灰岩";
            case DIORITE: return "闪长岩";
            case ANDESITE: return "安山岩";
            case GRANITE: return "花岗岩";
            case CALCITE: return "方解石";
            case DIRT: return "泥土";
            case GRAVEL: return "沙砾";
            case SAND: return "沙子";
            case SANDSTONE: return "砂岩";
            default: return m.name();
        }
    }

    public boolean contains(Location loc) {
        if (loc == null || !world.equals(loc.getWorld().getName())) return false;
        return loc.getBlockX() >= minX && loc.getBlockX() <= maxX
                && loc.getBlockY() >= minY && loc.getBlockY() <= maxY
                && loc.getBlockZ() >= minZ && loc.getBlockZ() <= maxZ;
    }

    /** 传送落点：矿场朝中心入口外一格草路，人站在矿场外，面前就是向上的矿体 */
    public Location spawn(World w) {
        int cx = (minX + maxX) / 2;
        int cz = (minZ + maxZ) / 2;
        int[] dist = { Math.abs(minX), Math.abs(maxX), Math.abs(minZ), Math.abs(maxZ) };
        int side = 0;
        for (int i = 1; i < 4; i++) if (dist[i] < dist[side]) side = i;
        int x = cx, z = cz, outX = 0, outZ = 0;
        if (side == 0) { x = minX; outX = -1; }
        else if (side == 1) { x = maxX; outX = 1; }
        else if (side == 2) { z = minZ; outZ = -1; }
        else { z = maxZ; outZ = 1; }
        return new Location(w, x + outX + 0.5, 65.0, z + outZ + 0.5);
    }

    public int volume() {
        return (maxX - minX + 1) * (maxY - minY + 1) * (maxZ - minZ + 1);
    }

    public String sizeText() {
        return (maxX - minX + 1) + "×" + (maxY - minY + 1) + "×" + (maxZ - minZ + 1)
                + " (" + volume() + "格)";
    }

    public Material weightedOre(Random rnd) {
        int total = 0;
        for (int w : pool.values()) total += w;
        if (total <= 0) return pool.keySet().iterator().next();
        int r = rnd.nextInt(total);
        for (Map.Entry<Material, Integer> e : pool.entrySet()) {
            r -= e.getValue();
            if (r < 0) return e.getKey();
        }
        return pool.keySet().iterator().next();
    }

    public Material nextRotateOre() {
        List<Material> keys = new ArrayList<>(pool.keySet());
        if (keys.isEmpty()) return Material.COAL_ORE;
        rotateIndex = (rotateIndex + 1) % keys.size();
        currentOre = keys.get(rotateIndex);
        nextRotate = System.currentTimeMillis() + rotateSeconds * 1000L;
        return currentOre;
    }

    public Material activeOre(Random rnd) {
        if (mode == Mode.RANDOM) return weightedOre(rnd);
        if (mode == Mode.FIXED) return fixedOre;
        return currentOre == null ? nextRotateOre() : currentOre;
    }

    public long remainResetMillis(long now) {
        if (autoResetSeconds <= 0) return -1;
        long left = lastReset + autoResetSeconds * 1000L - now;
        return Math.max(0, left);
    }

    public String statusLine(long now) {
        String modeText = mode.cn();
        if (mode == Mode.FIXED) modeText += " (" + cnName(fixedOre) + ")";
        else if (mode == Mode.ROTATE) {
            modeText += " · 当前 " + cnName(currentOre)
                    + " / 下次 " + Math.max(0, (nextRotate - now) / 1000) + "s";
        }
        long left = remainResetMillis(now) / 1000;
        String reset = left < 0 ? "关闭" : (left / 60) + "分" + (left % 60) + "秒后";
        return ChatColor.AQUA + "[" + id + "档] " + name + ChatColor.GRAY + " | "
                + ChatColor.GOLD + "尺寸 " + sizeText() + ChatColor.GRAY + " | "
                + ChatColor.YELLOW + modeText + ChatColor.GRAY + " | "
                + ChatColor.GREEN + "密度 " + (int) (density * 100) + "%" + ChatColor.GRAY + " | "
                + ChatColor.WHITE + "重置: " + reset;
    }

    /** 可替换的自然方块：无论矿场基底与原生地形是否一致，都能正常布矿 */
    public static final Set<Material> NATURAL = new LinkedHashSet<>(Arrays.asList(
            Material.STONE, Material.DEEPSLATE, Material.NETHERRACK, Material.BASALT,
            Material.TUFF, Material.DIORITE, Material.ANDESITE, Material.GRANITE, Material.CALCITE,
            Material.DIRT, Material.GRAVEL, Material.SAND, Material.SANDSTONE,
            Material.COBBLESTONE, Material.WATER
    ));

    /** 判断某方块是否属于可替换层（保护建筑、基岩、照明等） */
    public boolean replaceable(Material mat) {
        if (mat == null || mat.isAir()) return true;
        if (mat == Material.BEDROCK || mat == Material.BARRIER || mat == Material.SEA_LANTERN) return false;
        return mat == base || NATURAL.contains(mat) || ALL_ORES.contains(mat);
    }

    /** 生成待写入的方块列表（一次性算好随机分布，之后分批写入主线程） */
    public List<Cell> plan() {
        Random rnd = new Random();
        List<Cell> cells = new ArrayList<>();
        int total = (maxX - minX + 1) * (maxY - minY + 1) * (maxZ - minZ + 1);
        int target = Math.max(1, (int) (total * density));

        // 矿体从草平台向上整块生成，全部层都可刷矿
        for (int x = minX; x <= maxX; x++) {
            for (int z = minZ; z <= maxZ; z++) {
                for (int y = minY; y <= maxY; y++) {
                    cells.add(new Cell(x, y, z, base));
                }
            }
        }

        // 撒矿：按小矿脉聚集，1~3 格连块，更接近真实矿场
        int placed = 0;
        int attempts = 0;
        Set<Long> used = new HashSet<>();
        while (placed < target && attempts < target * 30 + 500) {
            attempts++;
            int x = minX + rnd.nextInt(maxX - minX + 1);
            int z = minZ + rnd.nextInt(maxZ - minZ + 1);
            int y = minY + rnd.nextInt(maxY - minY + 1);
            Material ore = activeOre(rnd);
            int vein = 1 + rnd.nextInt(3);
            for (int k = 0; k < vein && placed < target; k++) {
                int cx = x + (k == 0 ? 0 : rnd.nextInt(3) - 1);
                int cz = z + (k == 0 ? 0 : rnd.nextInt(3) - 1);
                int cy = y + (k == 0 ? 0 : rnd.nextInt(3) - 1);
                if (cx < minX || cx > maxX || cz < minZ || cz > maxZ || cy < minY || cy > maxY) continue;
                long key = ((long) (cx - minX) << 20) | ((long) (cy - minY) << 10) | (cz - minZ);
                if (!used.add(key)) continue;
                cells.add(new Cell(cx, cy, cz, ore));
                placed++;
            }
        }
        return cells;
    }

    public static class Cell {
        public final int x, y, z;
        public final Material mat;
        public final boolean force;
        public Cell(int x, int y, int z, Material mat) { this(x, y, z, mat, false); }
        public Cell(int x, int y, int z, Material mat, boolean force) {
            this.x = x; this.y = y; this.z = z; this.mat = mat; this.force = force;
        }
        public void apply(World w) {
            Block b = w.getBlockAt(x, y, z);
            if (b.getType() != mat) b.setType(mat, false);
        }
    }
}
