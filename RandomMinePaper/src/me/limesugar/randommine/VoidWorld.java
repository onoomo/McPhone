package me.limesugar.randommine;

import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.GameRule;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.WorldBorder;
import org.bukkit.WorldCreator;
import org.bukkit.WorldType;
import org.bukkit.Chunk;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.FaceAttachable;
import io.papermc.paper.event.packet.PlayerChunkLoadEvent;
import io.papermc.paper.math.Position;
import org.bukkit.block.data.type.Switch;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.Entity;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Player;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.NamespacedKey;
import org.bukkit.util.Vector;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.CreatureSpawnEvent;
import org.bukkit.event.entity.EntitySpawnEvent;
import org.bukkit.event.block.Action;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerChangedWorldEvent;

import java.util.*;

/**
 * 独立虚空世界：纯空超平坦 + 世界边界；
 * 中心一圈一层草方块，1-6 档矿场围绕分布、每档有玻璃围栏边界并留入口，
 * 玩家可自由进出，背包（含商店换到的物品）完整保留。
 */
public class VoidWorld implements Listener {

    public static final String DEFAULT_NAME = "minevoid";
    public static final int SURFACE_Y = 64;      // 草方块环与矿场矿体顶层同高
    public static final int WALK_Y = SURFACE_Y + 1; // 玩家站立层（矿场最上层通道，与草环站立面齐平）
    public static final int R_IN = 6;            // 中心环内半径
    public static final int R_OUT = 10;          // 中心环外半径
    public static final int RING_RADIUS = 42;    // 6 档矿场中心到原点的距离
    public static final int BORDER_SIZE = 160;   // 世界边界边长（半径 80）
    public static final int FALL_Y = 40;         // 低于此高度自动救回中心环
    public static final Location EXIT_BUTTON = new Location(null, 0, WALK_Y, 0);   // 中心返回主世界按钮
    public static final int POND_X0 = 2, POND_X1 = 8, POND_Z0 = -8, POND_Z1 = -2;  // 中心钓鱼池塘（7×7 池沿 + 5×5 水，可下水游泳）
    public static final int POND_WATER_Y0 = SURFACE_Y - 2; // 池水底格 y=62（水深 3 格：62..64）
    public static final int POND_FLOOR_Y = SURFACE_Y - 3;  // 池底沙 y=61，玩家站 y=62
    /** 中心平台向东延伸的浮空积分榜小平台（x=10..17, z=-2..2；不碰池塘与 6 条草路） */
    public static final int BOARD_X0 = 10, BOARD_X1 = 17, BOARD_Z0 = -2, BOARD_Z1 = 2;
    public static final double BOARD_TEXT_X = 14.5, BOARD_TEXT_Z = 0.5;
    public static final double BOARD_TOP_Y = WALK_Y + 4.6; // 标题行高度
    public static final double BOARD_ROW_GAP = 0.6;         // 每行浮空字间距
    public static final int BOARD_ROWS = 6;                 // 标题 + 1-5 名
    public static final double BOARD_ME_Y = BOARD_TOP_Y - BOARD_ROWS * BOARD_ROW_GAP; // 个人排名行

    public final RandomMinePaper plugin;
    public String worldName = DEFAULT_NAME;
    public boolean enabled = true;
    public final Map<UUID, Location> returnPos = new HashMap<>();
    private final Map<UUID, Boolean> lastInMine = new HashMap<>();
    /** 1-6 档路中间浮空倒计时文字实体 */
    private final Map<Integer, UUID> timerTexts = new HashMap<>();
    private final Map<Integer, Location> timerTextLocs = new HashMap<>();
    private boolean spawningTimerText = false;
    public boolean isSpawningTimerText() { return spawningTimerText; }
    private NamespacedKey timerKey() { return new NamespacedKey(plugin, "rmine_timer"); }
    /** 小平台浮空积分榜（共享前 5 名 + 仅本人可见的「我的排名」行） */
    private final Map<Integer, UUID> boardShared = new HashMap<>();
    private final Map<UUID, UUID> boardMe = new HashMap<>();
    private final Map<UUID, String> boardNameCache = new HashMap<>();
    private boolean spawningBoardText = false;
    public boolean isSpawningBoardText() { return spawningBoardText; }
    private NamespacedKey boardKey() { return new NamespacedKey(plugin, "rmine_board"); }
    private NamespacedKey boardMeKey() { return new NamespacedKey(plugin, "rmine_board_me"); }
    /** 掉入虚空救回的安全落脚点（草平台内有实体方块支撑） */
    public static final Location SAFE_POS = new Location(null, 0.5, WALK_Y, 4.5);
    private final Map<UUID, Long> lastRescue = new HashMap<>();
    /** 草地层以下物理清空：y < SURFACE_Y 除池塘水体/池底/池壁外全部为 AIR，服务端真删 */
    private static final int PURGE_MIN_Y = 0;
    private static final int PURGE_MAX_Y = SURFACE_Y - 1; // 草方块/池沿在 y=64，清空其下方 y<=63
    /** 非 OP 客户端隐藏草地以下 OP 新放的方块（服务端真实存在，OP 可见） */
    private static final BlockData AIR_DATA = Material.AIR.createBlockData();
    private final Map<UUID, Boolean> veilAdmin = new HashMap<>();
    private final Map<UUID, ArrayDeque<Chunk>> veilQueue = new HashMap<>();
    private int veilTask = -1;

    /** 矿场入口动态边界门：玩家进入矿场后自动封门，点门口按钮才放行 */
    private static final Material GATE_BLOCK = Material.GLASS; // 整块玻璃，碰撞箱完整（避免基岩版穿过玻璃板）
    private static final Material GATE_BUTTON = Material.STONE_BUTTON;
    private static final class GateState {
        boolean closed = false;
        final List<Location> doorBlocks = new ArrayList<>();
        Location button = null;
        long openedUntil = 0L;
    }
    private final Map<Integer, GateState> gateStates = new HashMap<>();
    private final Map<UUID, Long> buttonExitGrace = new HashMap<>();
    /** 玩家被封闭在哪一档矿场内（只靠点门口按钮或 OP 传送命令解除） */
    private final Map<UUID, Integer> lockedMine = new HashMap<>();

    /** 矿场外圈封闭墙顶部高度：比矿体最高层再高 2 格，翻不过去 */
    public static int fenceTop(Mine m) {
        return WALK_Y + Math.max(3, (m.maxY - m.minY + 1) + 1);
    }

    /** 矿场封顶高度：紧贴外圈高墙顶部上方，彻底封死从顶部翻出/爬上墙顶的路径 */
    public static int roofY(Mine m) {
        return fenceTop(m) + 1;
    }

    public VoidWorld(RandomMinePaper plugin) {
        this.plugin = plugin;
    }

    public void load() {
        enabled = plugin.getConfig().getBoolean("void-world.enabled", true);
        String n = plugin.getConfig().getString("void-world.name", DEFAULT_NAME);
        worldName = (n == null || n.trim().isEmpty()) ? DEFAULT_NAME : n.trim();
    }

    public void save(org.bukkit.configuration.ConfigurationSection s) {
        s.set("enabled", enabled);
        s.set("name", worldName);
    }

    public World world() {
        return Bukkit.getWorld(worldName);
    }

    /** 创建虚空世界；返回是否首次创建 */
    public boolean ensureWorld() {
        if (!enabled) return false;
        World w = world();
        if (w != null) return false;
        w = new WorldCreator(worldName)
                .environment(World.Environment.NORMAL)
                .type(WorldType.FLAT)
                .generatorSettings("{\"layers\":[],\"biome\":\"minecraft:plains\"}")
                .createWorld();
        if (w == null) {
            plugin.getLogger().warning("创建虚空世界失败: " + worldName);
            return false;
        }
        applyMobRules(w);
        w.setGameRule(GameRule.KEEP_INVENTORY, true);
        w.setGameRule(GameRule.DO_DAYLIGHT_CYCLE, false);
        w.setGameRule(GameRule.DO_FIRE_TICK, false);
        WorldBorder border = w.getWorldBorder();
        border.setCenter(0, 0);
        border.setSize(BORDER_SIZE);
        border.setDamageAmount(0);
        border.setDamageBuffer(0);
        border.setWarningDistance(8);
        w.setSpawnLocation(0, WALK_Y, 8);
        plugin.getLogger().info("已创建虚空矿场世界 " + worldName + "，边界 " + BORDER_SIZE + " 格");
        return true;
    }

    /** 强制关闭矿场世界的一切生物自然生成/刷怪笼/巡逻/交易（含已存在存档，防止规则被改回） */
    public void applyMobRules(World w) {
        if (w == null) return;
        w.setGameRule(GameRule.DO_MOB_SPAWNING, false);
        w.setGameRule(GameRule.MOB_GRIEFING, false);
        w.setGameRule(GameRule.DO_PATROL_SPAWNING, false);
        w.setGameRule(GameRule.DO_TRADER_SPAWNING, false);
        w.setGameRule(GameRule.DO_WARDEN_SPAWNING, false);
        w.setGameRule(GameRule.SPAWNER_BLOCKS_ENABLED, false);
    }

    /** 判断是否为需要禁止的生物（蝙蝠、怪物、动物、水生生物、盔甲架等；玩家、掉落物、鱼钩、浮空字除外） */
    private boolean isForbiddenMob(Entity e) {
        if (e == null || e instanceof Player) return false;
        if (e instanceof ArmorStand
                && (spawningTimerText || spawningBoardText || isTimerText(e) || isBoardText(e))) return false;
        return e instanceof Mob || e instanceof LivingEntity;
    }

    private boolean isTimerText(Entity e) {
        if (!(e instanceof ArmorStand)) return false;
        Integer id = e.getPersistentDataContainer().get(timerKey(), PersistentDataType.INTEGER);
        return id != null;
    }

    private boolean isBoardText(Entity e) {
        if (!(e instanceof ArmorStand)) return false;
        PersistentDataContainer pdc = e.getPersistentDataContainer();
        return pdc.has(boardKey(), PersistentDataType.INTEGER)
                || pdc.has(boardMeKey(), PersistentDataType.STRING);
    }

    /** 清扫矿场世界内所有漏网生物（含蝙蝠、被传送/骑乘带入的坐骑宠物等） */
    public int clearMobs() {
        World w = world();
        if (!enabled || w == null) return 0;
        int removed = 0;
        for (Entity e : new ArrayList<>(w.getEntities())) {
            if (!isForbiddenMob(e)) continue;
            if (e.getPassengers() != null) for (Entity pax : new ArrayList<>(e.getPassengers())) e.eject();
            e.remove();
            removed++;
        }
        return removed;
    }

    /** 把 6 档矿场重新布局到虚空世界（围绕中心草方块环，各档互不重叠） */
    public void relocateMines() {
        int[] sizes = {8, 12, 16, 20, 24, 30};
        int[] heights = {5, 6, 7, 8, 9, 10};
        for (int id = 1; id <= RandomMinePaper.MINES; id++) {
            Mine m = plugin.mines.get(id);
            double ang = Math.toRadians(60.0 * (id - 1) + 30);
            int cx = (int) Math.round(Math.cos(ang) * RING_RADIUS);
            int cz = (int) Math.round(Math.sin(ang) * RING_RADIUS);
            int w = sizes[id - 1];
            int h = heights[id - 1];
            m.world = worldName;
            m.minX = cx - w / 2;
            m.maxX = m.minX + w - 1;
            m.minZ = cz - w / 2;
            m.maxZ = m.minZ + w - 1;
            // 矿体一律从草平台（y=64）向上堆起，玩家站在矿场外一格的草路上（y=65）朝矿体挖
            m.minY = SURFACE_Y + 1;
            m.maxY = m.minY + h - 1;
            m.enabled = true;
        }
        plugin.persistConfig();
    }

    /**
     * 物理清空草地层以下全部结构与方块（直接删除服务端方块，不是客户端隐藏）。
     * 范围：世界边界内 y=0..63；仅保留中心钓鱼池塘的池底/池水/池壁，保证可下水游泳。
     */
    public int purgeBelowSurface() {
        World w = world();
        if (w == null) return 0;
        int c = (BORDER_SIZE / 2) >> 4; // 世界边界半径 80 → chunk -5..5
        int removed = 0;
        for (int cx = -c; cx <= c; cx++) {
            for (int cz = -c; cz <= c; cz++) {
                Chunk ch = w.getChunkAt(cx, cz);
                int bx = cx << 4, bz = cz << 4;
                for (int lx = 0; lx < 16; lx++) {
                    int x = bx + lx;
                    boolean pondX = x >= POND_X0 && x <= POND_X1;
                    for (int lz = 0; lz < 16; lz++) {
                        int z = bz + lz;
                        boolean pond = pondX && inPondXZ(x, z);
                        for (int y = PURGE_MIN_Y; y <= PURGE_MAX_Y; y++) {
                            if (pond && y >= POND_FLOOR_Y) continue; // 池塘池底/水/池壁必须保留
                            Block b = ch.getBlock(lx, y, lz);
                            if (b.getType().isAir()) continue;
                            b.setType(Material.AIR, false);
                            removed++;
                        }
                    }
                }
            }
        }
        plugin.getLogger().info("草地层以下已物理清空：y=" + PURGE_MIN_Y + ".." + PURGE_MAX_Y
                + " 共删除 " + removed + " 格方块（仅保留中心池塘结构）");
        return removed;
    }

    /** 生成中心草方块平台、通往 6 档入口的草路、围栏边界与出口方块 */
    public void buildStructures() {
        World w = world();
        if (w == null) return;

        // 0. 物理清空草地层以下全部结构与方块（仅保留池塘水体/池底/池壁）
        purgeBelowSurface();

        // 1. 中间区域整片一层草方块（y=64），并一路铺到 6 档矿场入口
        for (int x = -R_OUT; x <= R_OUT; x++) {
            for (int z = -R_OUT; z <= R_OUT; z++) {
                if (x * x + z * z <= R_OUT * R_OUT) {
                    w.getBlockAt(x, SURFACE_Y, z).setType(Material.GRASS_BLOCK, false);
                }
            }
        }
        // 平台外缘护栏与草路护栏统一由 fillFenceGaps 按「可走区域闭合边界」生成，杜绝任何缺口/掉虚空
        for (int i = 0; i < 6; i++) {
            double ang = Math.toRadians(60.0 * i + 30);
            int lx = (int) Math.round(Math.cos(ang) * (R_OUT - 2));
            int lz = (int) Math.round(Math.sin(ang) * (R_OUT - 2));
            w.getBlockAt(lx, WALK_Y, lz).setType(Material.SEA_LANTERN, false);
        }
        // 2. 每档矿场的边界围栏 + 草路（铺进入口内侧 3 格）
        for (int id = 1; id <= RandomMinePaper.MINES; id++) {
            Mine m = plugin.mines.get(id);
            buildMineBorder(w, m);
        }
        // 2.1 按中心平台 + 积分榜平台 + 6 条草路的闭合外沿，一次性补齐整块玻璃护栏与脚下草方块
        fillFenceGaps(w);
        // 2.2 中心平台向东延伸的浮空积分榜小平台：清掉周边玻璃，开放进出
        buildLeaderboardPlatform(w);
        // 2.5 每档矿场最底下一层（y=64）铺石砖地板，禁止挖掘，防止挖穿掉进虚空
        for (Mine m : plugin.mines.values()) {
            if (!worldName.equals(m.world)) continue;
            for (int x = m.minX; x <= m.maxX; x++) {
                for (int z = m.minZ; z <= m.maxZ; z++) {
                    w.getBlockAt(x, SURFACE_Y, z).setType(Material.STONE_BRICKS, false);
                }
            }
        }
        w.getBlockAt(0, SURFACE_Y, 0).setType(Material.GOLD_BLOCK, false);
        Switch btn = (Switch) Material.STONE_BUTTON.createBlockData();
        btn.setAttachedFace(FaceAttachable.AttachedFace.FLOOR);
        btn.setFacing(BlockFace.NORTH);
        w.getBlockAt(EXIT_BUTTON).setBlockData(btn, false);
        for (int dx : new int[]{-2, 2}) {
            for (int dz : new int[]{-2, 2}) {
                w.getBlockAt(dx, WALK_Y, dz).setType(Material.SEA_LANTERN, false);
            }
        }

        // 6 档矿场内部入口两侧的两座商店（讲台 / 木桶）与木桶前一格机器人产出箱
        plugin.shop.placeShops(w);
        // 中心钓鱼池塘（石砖池沿 + 5×5 三格深静水 + 沙子池底，可下水游泳）
        buildPond(w);
        // 6 条草路中间放纯浮空字倒计时
        buildTimerSigns();
        updateTimerSigns();
        // 东侧小平台上的浮空积分榜（TOP 5 + 我的排名）
        buildLeaderboardTexts();
        updateLeaderboard();
        plugin.getLogger().info("虚空世界结构已生成：中心返回按钮 + 草方块平台 + 东侧浮空积分榜小平台 + 6 条草路浮空字倒计时 + 6 档向上矿体边界 + 矿场内商店与木桶前产出箱");
    }

    /** 中心平台向东延伸的积分榜小平台：开放无玻璃护栏，草方块地面 + 四角海晶灯，随时可走近看榜 */
    public void buildLeaderboardPlatform(World w) {
        if (w == null) return;
        // 清掉池塘东侧、中心通往小平台的连接带与小平台四周残留的玻璃/玻璃板，保证进得去
        int cx0 = 7, cx1 = BOARD_X1 + 1, cz0 = -4, cz1 = BOARD_Z1 + 1;
        for (int x = cx0; x <= cx1; x++) {
            for (int z = cz0; z <= cz1; z++) {
                if (inPondXZ(x, z)) continue;
                for (int y = WALK_Y; y <= WALK_Y + 2; y++) {
                    Block b = w.getBlockAt(x, y, z);
                    Material t = b.getType();
                    if (t == GATE_BLOCK || t == Material.GLASS_PANE) {
                        b.setType(Material.AIR, false);
                    }
                }
            }
        }
        // 平台外沿再铺一格草地板，开放后脚下连续不出现虚空三角洞（不动池塘与收购桶）
        for (int x = cx0; x <= cx1; x++) {
            for (int z = cz0; z <= cz1; z++) {
                if (inPondXZ(x, z)) continue;
                if (x == MineShop.CENTER_FISH_SHOP.getBlockX()
                        && z == MineShop.CENTER_FISH_SHOP.getBlockZ()) continue;
                w.getBlockAt(x, SURFACE_Y, z).setType(Material.GRASS_BLOCK, false);
                w.getBlockAt(x, WALK_Y, z).setType(Material.AIR, false);
            }
        }
        for (int x : new int[]{BOARD_X0 + 1, BOARD_X1 - 1}) {
            for (int z : new int[]{BOARD_Z0, BOARD_Z1}) {
                w.getBlockAt(x, WALK_Y, z).setType(Material.SEA_LANTERN, false);
            }
        }
    }

    /** 现有存档换 jar 后自动打开积分榜通道（幂等，只清小平台周边玻璃，不动其它护栏） */
    public void ensureBoardPlatformOpen() {
        if (!enabled) return;
        buildLeaderboardPlatform(world());
    }

    /** 中心钓鱼池塘：7×7 石砖池沿 + 5×5 三格深静水 + 沙子池底，玩家可下水游泳 */
    public void buildPond(World w) {
        if (w == null) return;
        for (int x = POND_X0; x <= POND_X1; x++) {
            for (int z = POND_Z0; z <= POND_Z1; z++) {
                boolean rim = (x == POND_X0 || x == POND_X1 || z == POND_Z0 || z == POND_Z1);
                w.getBlockAt(x, SURFACE_Y, z).setType(rim ? Material.STONE_BRICKS : Material.WATER, false);
                w.getBlockAt(x, POND_FLOOR_Y, z).setType(rim ? Material.STONE_BRICKS : Material.SAND, false);
                for (int y = POND_WATER_Y0; y < SURFACE_Y; y++) {
                    w.getBlockAt(x, y, z).setType(rim ? Material.STONE_BRICKS : Material.WATER, false);
                }
                w.getBlockAt(x, WALK_Y, z).setType(Material.AIR, false);
            }
        }
        w.getBlockAt(POND_X1, WALK_Y, POND_Z0).setType(Material.SEA_LANTERN, false);
    }

    /** 池塘水平范围（含池沿） */
    public static boolean inPondXZ(int x, int z) {
        return x >= POND_X0 && x <= POND_X1 && z >= POND_Z0 && z <= POND_Z1;
    }

    /** 池塘结构（池沿、水、池底、海晶灯与渔获收购桶）受保护，任何人都不能拆 */
    public boolean isPondBlock(Block b) {
        if (b == null || !worldName.equals(b.getWorld().getName())) return false;
        if (b.getX() == MineShop.CENTER_FISH_SHOP.getBlockX()
                && b.getY() == MineShop.CENTER_FISH_SHOP.getBlockY()
                && b.getZ() == MineShop.CENTER_FISH_SHOP.getBlockZ()) return true;
        if (b.getY() < POND_FLOOR_Y || b.getY() > WALK_Y) return false;
        int x = b.getX(), z = b.getZ();
        return inPondXZ(x, z);
    }

    /** 1-6 条草路中间浮空倒计时的位置 */
    private int[] timerPos(Mine m) {
        int[] g = gateOf(m);
        double a = Math.atan2(g[1], g[0]);
        int sx = (int) Math.round(Math.cos(a) * (R_OUT - 1));
        int sz = (int) Math.round(Math.sin(a) * (R_OUT - 1));
        int tx = g[0] - g[2], tz = g[1] - g[3];
        return new int[]{(sx + tx) / 2, (sz + tz) / 2};
    }

    /** 重建 6 个纯浮空倒计时字（无任何方块） */
    public void buildTimerSigns() {
        timerTexts.clear();
        timerTextLocs.clear();
        World w = world();
        if (w == null) return;
        // 先常驻加载 6 个倒计时所在区块，确保存档中的浮空字实体可被读到并幂等重建
        for (int id = 1; id <= RandomMinePaper.MINES; id++) {
            Mine m = plugin.mines.get(id);
            if (m == null || !worldName.equals(m.world)) continue;
            int[] p = timerPos(m);
            try { w.addPluginChunkTicket(p[0] >> 4, p[1] >> 4, plugin); } catch (Exception ignored) {}
        }
        // 清理已存在的浮空字实体，避免重复生成
        for (Entity e : new ArrayList<>(w.getEntities())) {
            if (e instanceof ArmorStand && e.getPersistentDataContainer().has(timerKey(), PersistentDataType.INTEGER)) {
                e.remove();
            }
        }
        for (int id = 1; id <= RandomMinePaper.MINES; id++) {
            Mine m = plugin.mines.get(id);
            if (m == null || !worldName.equals(m.world)) continue;
            int[] p = timerPos(m);
            spawnTimerText(w, id, p[0], p[1]);
        }
    }

    /** 生成一个隐形盔甲架承载浮空倒计时文字，Java/基岩版均显示为悬浮字 */
    private ArmorStand spawnTimerText(World w, int id, int mx, int mz) {
        Location loc = new Location(w, mx + 0.5, WALK_Y + 1.35, mz + 0.5);
        spawningTimerText = true;
        ArmorStand as;
        try {
            as = w.spawn(loc, ArmorStand.class);
        } finally {
            spawningTimerText = false;
        }
        as.setVisible(false);
        as.setMarker(false);
        as.setGravity(false);
        as.setSmall(true);
        as.setInvulnerable(true);
        as.setSilent(true);
        as.setCanPickupItems(false);
        as.setCollidable(false);
        as.setCustomNameVisible(true);
        try { w.addPluginChunkTicket(mx >> 4, mz >> 4, plugin); } catch (Exception ignored) {}
        as.setCustomName(ChatColor.GOLD + "[" + id + "档] " + ChatColor.GREEN + "等待刷新");
        as.getPersistentDataContainer().set(timerKey(), PersistentDataType.INTEGER, id);
        timerTexts.put(id, as.getUniqueId());
        timerTextLocs.put(id, loc);
        return as;
    }

    /** 找到已存在的对应档位浮空字，避免区块重载时重复生成 */
    private ArmorStand findTimerText(World w, int id, Location loc) {
        try { w.addPluginChunkTicket(loc.getBlockX() >> 4, loc.getBlockZ() >> 4, plugin); } catch (Exception ignored) {}
        for (Entity e : w.getEntitiesByClass(ArmorStand.class)) {
            Integer marked = e.getPersistentDataContainer().get(timerKey(), PersistentDataType.INTEGER);
            if (marked != null && marked == id && e.getWorld().getName().equals(worldName)) {
                return (ArmorStand) e;
            }
        }
        return spawnTimerText(w, id, loc.getBlockX(), loc.getBlockZ());
    }

    /** 每秒刷新 6 条草路中间的浮空倒计时字 */
    public void updateTimerSigns() {
        if (!enabled) return;
        World w = world();
        if (w == null) return;
        if (timerTexts.isEmpty()) buildTimerSigns();
        long now = System.currentTimeMillis();
        for (int id = 1; id <= RandomMinePaper.MINES; id++) {
            Mine m = plugin.mines.get(id);
            if (m == null || !worldName.equals(m.world)) continue;
            UUID uid = timerTexts.get(id);
            Entity e = uid == null ? null : Bukkit.getEntity(uid);
            ArmorStand as;
            if (e instanceof ArmorStand && worldName.equals(e.getWorld().getName())) {
                as = (ArmorStand) e;
            } else {
                Location l = timerTextLocs.get(id);
                if (l == null) {
                    int[] p = timerPos(m);
                    as = spawnTimerText(w, id, p[0], p[1]);
                } else {
                    as = findTimerText(w, id, l);
                }
            }
            String time;
            if (!plugin.autoResetEnabled || m.autoResetSeconds <= 0) {
                time = ChatColor.RED + "关闭";
            } else {
                long left = Math.max(0, m.remainResetMillis(now) / 1000);
                time = ChatColor.GREEN + String.format("%02d:%02d", left / 60, left % 60);
            }
            String mode = m.mode.cn();
            if (m.mode == Mine.Mode.ROTATE && m.currentOre != null) {
                mode += " " + Mine.cnName(m.currentOre);
            }
            as.setCustomName(ChatColor.GOLD + "[" + m.id + "档] " + ChatColor.WHITE + "刷新倒计时 "
                    + time + ChatColor.DARK_GRAY + " | " + ChatColor.AQUA + mode);
            as.setCustomNameVisible(true);
        }
    }

    // ==================== 东侧小平台：浮空积分榜（TOP 5 + 我的排名） ====================

    /** 重建标题 + 1-5 名共 6 行共享浮空字 */
    public void buildLeaderboardTexts() {
        World w = world();
        if (w == null) return;
        try { w.addPluginChunkTicket((int) BOARD_TEXT_X >> 4, (int) BOARD_TEXT_Z >> 4, plugin); } catch (Exception ignored) {}
        for (Entity e : new ArrayList<>(w.getEntities())) {
            if (isBoardText(e)) e.remove();
        }
        boardShared.clear();
        boardMe.clear();
        for (int row = 0; row < BOARD_ROWS; row++) {
            ArmorStand as = spawnBoardStand(w, BOARD_TEXT_X, BOARD_TOP_Y - row * BOARD_ROW_GAP, BOARD_TEXT_Z);
            as.getPersistentDataContainer().set(boardKey(), PersistentDataType.INTEGER, row);
            boardShared.put(row, as.getUniqueId());
        }
        for (Player p : Bukkit.getOnlinePlayers()) {
            if (worldName.equals(p.getWorld().getName())) ensureMeRow(p);
        }
    }

    /** 生成隐形盔甲架承载浮空榜文字，Java/基岩版均显示为悬浮字 */
    private ArmorStand spawnBoardStand(World w, double x, double y, double z) {
        Location loc = new Location(w, x, y, z);
        spawningBoardText = true;
        ArmorStand as;
        try {
            as = w.spawn(loc, ArmorStand.class);
        } finally {
            spawningBoardText = false;
        }
        as.setVisible(false);
        as.setMarker(false);
        as.setGravity(false);
        as.setSmall(true);
        as.setInvulnerable(true);
        as.setSilent(true);
        as.setCanPickupItems(false);
        as.setCollidable(false);
        as.setCustomNameVisible(true);
        try { w.addPluginChunkTicket(loc.getBlockX() >> 4, loc.getBlockZ() >> 4, plugin); } catch (Exception ignored) {}
        return as;
    }

    private ArmorStand boardStand(UUID uid) {
        Entity e = uid == null ? null : Bukkit.getEntity(uid);
        return (e instanceof ArmorStand && worldName.equals(e.getWorld().getName())) ? (ArmorStand) e : null;
    }

    /** 每秒刷新浮空积分榜：共享 1-5 名 + 每位在线玩家仅自己可见的「我的排名」 */
    public void updateLeaderboard() {
        if (!enabled) return;
        World w = world();
        if (w == null) return;
        if (boardShared.isEmpty()) { buildLeaderboardTexts(); return; }
        List<Map.Entry<UUID, Double>> rank = new ArrayList<>(plugin.shop.localPoints.entrySet());
        rank.sort((a, b) -> {
            int c = Double.compare(b.getValue(), a.getValue());
            return c != 0 ? c : a.getKey().compareTo(b.getKey());
        });
        ArmorStand title = boardStand(boardShared.get(0));
        if (title != null) {
            title.setCustomName(ChatColor.GOLD + "★ 矿场积分榜 TOP 5 ★"
                    + ChatColor.DARK_GRAY + "（仅本世界有效）");
            title.setCustomNameVisible(true);
        }
        for (int i = 0; i < 5; i++) {
            ArmorStand as = boardStand(boardShared.get(i + 1));
            if (as == null) continue;
            if (i < rank.size() && rank.get(i).getValue() > 0) {
                String name = playerName(rank.get(i).getKey());
                as.setCustomName(ChatColor.GOLD + "" + (i + 1) + ". " + ChatColor.WHITE + name
                        + ChatColor.GREEN + "  " + plugin.shop.fmt(rank.get(i).getValue())
                        + ChatColor.GRAY + " 积分");
            } else {
                as.setCustomName(ChatColor.GRAY + "" + (i + 1) + ". 虚位以待");
            }
            as.setCustomNameVisible(true);
        }
        // 清理已离开本世界玩家的私有排名行
        for (Iterator<Map.Entry<UUID, UUID>> it = boardMe.entrySet().iterator(); it.hasNext(); ) {
            Map.Entry<UUID, UUID> en = it.next();
            Player p = Bukkit.getPlayer(en.getKey());
            if (p == null || !p.isOnline() || !worldName.equals(p.getWorld().getName())) {
                ArmorStand as = boardStand(en.getValue());
                if (as != null) as.remove();
                it.remove();
            }
        }
        // 在线玩家各自的「我的排名」行
        for (Player p : Bukkit.getOnlinePlayers()) {
            if (!worldName.equals(p.getWorld().getName())) continue;
            ArmorStand me = ensureMeRow(p);
            if (me == null) continue;
            int myRank = -1;
            for (int i = 0; i < rank.size(); i++) {
                if (rank.get(i).getKey().equals(p.getUniqueId())) { myRank = i + 1; break; }
            }
            String r = myRank > 0 ? "#" + myRank : "未上榜";
            me.setCustomName(ChatColor.AQUA + "我的排名: " + ChatColor.YELLOW + r
                    + ChatColor.GRAY + " | " + ChatColor.GREEN + "积分 " + plugin.shop.fmt(plugin.shop.balance(p)));
            me.setCustomNameVisible(true);
        }
    }

    private String playerName(UUID uuid) {
        String cached = boardNameCache.get(uuid);
        if (cached != null) return cached;
        Player online = Bukkit.getPlayer(uuid);
        String name = online != null ? online.getName() : Bukkit.getOfflinePlayer(uuid).getName();
        if (name == null || name.isEmpty()) name = uuid.toString().substring(0, 8);
        boardNameCache.put(uuid, name);
        return name;
    }

    /** 为玩家创建/取得仅本人可见的排名行，并对其他玩家隐藏 */
    private ArmorStand ensureMeRow(Player p) {
        ArmorStand existing = boardStand(boardMe.get(p.getUniqueId()));
        if (existing != null) return existing;
        World w = world();
        if (w == null) return null;
        ArmorStand as = spawnBoardStand(w, BOARD_TEXT_X, BOARD_ME_Y, BOARD_TEXT_Z);
        as.getPersistentDataContainer().set(boardMeKey(), PersistentDataType.STRING, p.getUniqueId().toString());
        boardMe.put(p.getUniqueId(), as.getUniqueId());
        for (Player other : Bukkit.getOnlinePlayers()) {
            if (other.getUniqueId().equals(p.getUniqueId())) continue;
            try { other.hideEntity(plugin, as); } catch (Exception ignored) {}
        }
        return as;
    }

    /** 玩家进入世界时同步隐私可见性：隐藏他人的「我的排名」行，确保自己的行对自己可见 */
    public void syncLeaderboardVisibility(Player p) {
        for (Map.Entry<UUID, UUID> en : boardMe.entrySet()) {
            if (en.getKey().equals(p.getUniqueId())) continue;
            ArmorStand as = boardStand(en.getValue());
            if (as != null) {
                try { p.hideEntity(plugin, as); } catch (Exception ignored) {}
            }
        }
        ArmorStand mine = boardStand(boardMe.get(p.getUniqueId()));
        if (mine != null) {
            for (Player other : Bukkit.getOnlinePlayers()) {
                if (other.getUniqueId().equals(p.getUniqueId())) continue;
                try { other.hideEntity(plugin, mine); } catch (Exception ignored) {}
            }
        }
    }

    /** 玩家退出时立即移除其私有排名行 */
    public void removeLeaderboardRow(Player p) {
        UUID uid = boardMe.remove(p.getUniqueId());
        ArmorStand as = boardStand(uid);
        if (as != null) as.remove();
    }

    /** 入口信息：[gateX, gateZ, inX, inZ, side]，gate 为朝中心那一侧的矿场边界格 */
    public int[] gateOf(Mine m) {
        int cx = (m.minX + m.maxX) / 2;
        int cz = (m.minZ + m.maxZ) / 2;
        int[] dist = { Math.abs(m.minX), Math.abs(m.maxX), Math.abs(m.minZ), Math.abs(m.maxZ) };
        int side = 0;
        for (int i = 1; i < 4; i++) if (dist[i] < dist[side]) side = i;
        int gx = cx, gz = cz, ix = 0, iz = 0;
        if (side == 0) { gx = m.minX; ix = 1; }
        else if (side == 1) { gx = m.maxX; ix = -1; }
        else if (side == 2) { gz = m.minZ; iz = 1; }
        else { gz = m.maxZ; iz = -1; }
        return new int[]{gx, gz, ix, iz, side};
    }

    /** 为单档矿场生成外圈底部护栏（入口侧留 3 格）与停在入口外一格的草方块路 */
    public void buildMineBorder(World w, Mine m) {
        int bx0 = m.minX - 1, bx1 = m.maxX + 1;
        int bz0 = m.minZ - 1, bz1 = m.maxZ + 1;
        int[] g = gateOf(m);
        int gateX = g[0], gateZ = g[1], inX = g[2], inZ = g[3], side = g[4];

        // 外圈完整封闭高墙（高于矿体 2 格）：从底部补草方块消除悬空洞，防止从侧面/上方/下方绕出
        int fenceTop = fenceTop(m);
        for (int x = bx0; x <= bx1; x++) {
            for (int z = bz0; z <= bz1; z++) {
                boolean perim = x == bx0 || x == bx1 || z == bz0 || z == bz1;
                if (!perim) continue;
                // 外圈脚下补实心草方块，门口旁不会出现能掉进虚空的洞
                Block foot = w.getBlockAt(x, SURFACE_Y, z);
                if (foot.getType().isAir()) foot.setType(Material.GRASS_BLOCK, false);
                // 入口留空落在外圈围栏的朝中心那一条边（不是矿场边界本身）
                boolean gate = (side == 0) ? (x == bx0 && Math.abs(z - gateZ) <= 1)
                        : (side == 1) ? (x == bx1 && Math.abs(z - gateZ) <= 1)
                        : (side == 2) ? (z == bz0 && Math.abs(x - gateX) <= 1)
                        : (z == bz1 && Math.abs(x - gateX) <= 1);
                if (gate) {
                    // 清掉入口围栏，保证入口外一格畅通（箱子随后由 placeShops 放置）
                    for (int y = WALK_Y; y <= fenceTop; y++) {
                        w.getBlockAt(x, y, z).setType(Material.AIR, false);
                    }
                    continue;
                }
                boolean corner = (x == bx0 || x == bx1) && (z == bz0 || z == bz1);
                // 用海晶灯做灯柱（不是矿石，不会被矿场重置清掉）
                Material mat = (corner || (x + z) % 6 == 0) ? Material.SEA_LANTERN : GATE_BLOCK;
                for (int y = WALK_Y; y <= fenceTop; y++) {
                    w.getBlockAt(x, y, z).setType(mat, false);
                }
            }
        }
        // 草方块路：从中心平台铺到入口外一格，人站在矿场外一格，面前就是向上生成的矿体
        double a = Math.atan2(gateZ, gateX);
        int sx = (int) Math.round(Math.cos(a) * (R_OUT - 1));
        int sz = (int) Math.round(Math.sin(a) * (R_OUT - 1));
        int tx = gateX - inX;
        int tz = gateZ - inZ;
        paintGrass(w, sx, sz, tx, tz);
        buildMineRoof(w, m);
    }

    /** 矿场封顶：整片实心玻璃盖住外圈上方，玩家挖通矿体爬到顶部也无法翻出 */
    public void buildMineRoof(World w, Mine m) {
        int bx0 = m.minX - 1, bx1 = m.maxX + 1;
        int bz0 = m.minZ - 1, bz1 = m.maxZ + 1;
        int ry = roofY(m);
        for (int x = bx0; x <= bx1; x++) {
            for (int z = bz0; z <= bz1; z++) {
                boolean edge = x == bx0 || x == bx1 || z == bz0 || z == bz1;
                Material mat = (edge && (x + z) % 6 == 0) ? Material.SEA_LANTERN : Material.GLASS;
                w.getBlockAt(x, ry, z).setType(mat, false);
            }
        }
    }

    /** 是否为矿场封顶方块（禁止挖掘，防止拆顶从顶部绕出） */
    public boolean isRoofBlock(Block b) {
        if (b == null || !worldName.equals(b.getWorld().getName())) return false;
        for (Mine m : plugin.mines.values()) {
            if (!worldName.equals(m.world)) continue;
            if (b.getY() != roofY(m)) continue;
            if (b.getX() >= m.minX - 1 && b.getX() <= m.maxX + 1
                    && b.getZ() >= m.minZ - 1 && b.getZ() <= m.maxZ + 1) return true;
        }
        return false;
    }

    /**
     * 按「中心圆盘 + 6 条草路」的可走区域闭合边界补齐整块玻璃护栏与脚下草方块。
     * 可走格子的四邻域一旦落到区域外，该外侧格就补 2 格高实心玻璃，
     * 因此中心桥口、斜向草路的阶梯拐角、矿场入口外沿都不会再留下空缺或掉虚空三角洞。
     * 只补空气格，不覆盖已有商店、按钮、箱子、矿体、灯具与高墙。
     */
    public int fillFenceGaps(World w) {
        if (w == null) return 0;
        Set<Long> walk = new HashSet<>();
        for (int x = -R_OUT; x <= R_OUT; x++) {
            for (int z = -R_OUT; z <= R_OUT; z++) {
                if (x * x + z * z <= R_OUT * R_OUT) walk.add(key(x, z));
            }
        }
        // 东侧积分榜小平台并入可走区域，连接处不留玻璃墙，平台外沿自动闭合护栏
        for (int x = BOARD_X0; x <= BOARD_X1; x++) {
            for (int z = BOARD_Z0; z <= BOARD_Z1; z++) walk.add(key(x, z));
        }
        for (int id = 1; id <= RandomMinePaper.MINES; id++) {
            Mine m = plugin.mines.get(id);
            if (m == null || !worldName.equals(m.world)) continue;
            int[] g = gateOf(m);
            double a = Math.atan2(g[1], g[0]);
            int sx = (int) Math.round(Math.cos(a) * (R_OUT - 1));
            int sz = (int) Math.round(Math.sin(a) * (R_OUT - 1));
            int tx = g[0] - g[2], tz = g[1] - g[3];
            boolean alongX = Math.abs(tx - sx) >= Math.abs(tz - sz);
            // 4 倍细分插值，保证斜向草路连续不跳格；终点只取横向 3 格，不侵入矿体
            int steps = Math.max(1, Math.max(Math.abs(tx - sx), Math.abs(tz - sz))) * 4;
            for (int i = 0; i <= steps; i++) {
                int cx = sx + (tx - sx) * i / steps;
                int cz = sz + (tz - sz) * i / steps;
                if (i == steps) {
                    for (int s = -1; s <= 1; s++) {
                        walk.add(key(alongX ? cx : cx + s, alongX ? cz + s : cz));
                    }
                } else {
                    for (int dx = -1; dx <= 1; dx++) {
                        for (int dz = -1; dz <= 1; dz++) walk.add(key(cx + dx, cz + dz));
                    }
                }
            }
        }
        int changed = 0;
        // 可走格脚下补草，消除斜路锯齿造成的虚空三角洞
        for (Long k : walk) {
            int x = (int) (k >> 32), z = (int) (long) k;
            Block foot = w.getBlockAt(x, SURFACE_Y, z);
            if (foot.getType().isAir()) { foot.setType(Material.GRASS_BLOCK, false); changed++; }
        }
        // 闭合外沿补 2 格高整块玻璃
        Set<Long> edge = new HashSet<>();
        for (Long k : walk) {
            int x = (int) (k >> 32), z = (int) (long) k;
            if (!walk.contains(key(x + 1, z))) edge.add(key(x + 1, z));
            if (!walk.contains(key(x - 1, z))) edge.add(key(x - 1, z));
            if (!walk.contains(key(x, z + 1))) edge.add(key(x, z + 1));
            if (!walk.contains(key(x, z - 1))) edge.add(key(x, z - 1));
        }
        for (Long k : edge) {
            int x = (int) (k >> 32), z = (int) (long) k;
            Block foot = w.getBlockAt(x, SURFACE_Y, z);
            if (foot.getType().isAir()) { foot.setType(Material.GRASS_BLOCK, false); changed++; }
            Material mat = (Math.abs(x + z) % 8 == 0) ? Material.SEA_LANTERN : GATE_BLOCK;
            for (int y = WALK_Y; y <= WALK_Y + 1; y++) {
                Block b = w.getBlockAt(x, y, z);
                if (b.getType().isAir()) { b.setType(mat, false); changed++; }
            }
        }
        // 矿场外圈高墙缺口一并补齐（门口 3 格留给动态门，不覆盖）
        for (Mine m : plugin.mines.values()) {
            if (!worldName.equals(m.world)) continue;
            int bx0 = m.minX - 1, bx1 = m.maxX + 1;
            int bz0 = m.minZ - 1, bz1 = m.maxZ + 1;
            int[] g = gateOf(m);
            int gateX = g[0], gateZ = g[1], side = g[4];
            int top = fenceTop(m);
            for (int x = bx0; x <= bx1; x++) {
                for (int z = bz0; z <= bz1; z++) {
                    if (x != bx0 && x != bx1 && z != bz0 && z != bz1) continue;
                    boolean gate = (side == 0) ? (x == bx0 && Math.abs(z - gateZ) <= 1)
                            : (side == 1) ? (x == bx1 && Math.abs(z - gateZ) <= 1)
                            : (side == 2) ? (z == bz0 && Math.abs(x - gateX) <= 1)
                            : (z == bz1 && Math.abs(x - gateX) <= 1);
                    if (gate) continue;
                    boolean corner = (x == bx0 || x == bx1) && (z == bz0 || z == bz1);
                    Material mat = (corner || (x + z) % 6 == 0) ? Material.SEA_LANTERN : GATE_BLOCK;
                    for (int y = WALK_Y; y <= top; y++) {
                        Block b = w.getBlockAt(x, y, z);
                        if (b.getType().isAir()) { b.setType(mat, false); changed++; }
                    }
                }
            }
        }
        return changed;
    }

    private static long key(int x, int z) {
        return (((long) x) << 32) | (z & 0xffffffffL);
    }

    private void paintGrass(World w, int x0, int z0, int x1, int z1) {
        int steps = Math.max(1, Math.max(Math.abs(x1 - x0), Math.abs(z1 - z0)));
        for (int i = 0; i <= steps; i++) {
            int cx = x0 + (x1 - x0) * i / steps;
            int cz = z0 + (z1 - z0) * i / steps;
            for (int dx = -1; dx <= 1; dx++) {
                for (int dz = -1; dz <= 1; dz++) {
                    w.getBlockAt(cx + dx, SURFACE_Y, cz + dz).setType(Material.GRASS_BLOCK, false);
                }
            }
        }
    }

    /** 首次启用或 OP 重建虚空世界 */
    public void setup(boolean forceRelocate) {
        if (!enabled) return;
        boolean created = ensureWorld();
        if (created || forceRelocate || !isAllInVoid()) relocateMines();
        boolean needBuild = created || forceRelocate || !plugin.getConfig().getBoolean("void-built", false);
        World w = world();
        applyMobRules(w); // 每次开服/重建都强制禁生物，并清扫已有漏网生物
        clearMobs();
        if (!needBuild && w != null && !w.getBlockAt(EXIT_BUTTON).getType().name().endsWith("_BUTTON")) {
            needBuild = true;
        }
        if (needBuild) {
            buildStructures();
            plugin.getConfig().set("void-built", true);
            plugin.persistConfig();
            clearMobs();
        }
        ensureBoardPlatformOpen(); // 现有存档打开积分榜小平台通道，无需重建世界
    }

    public boolean isAllInVoid() {
        for (Mine m : plugin.mines.values()) if (!worldName.equals(m.world)) return false;
        return true;
    }

    /** 玩家离开虚空世界：回到进入前位置或主世界出生点（清包由世界切换事件统一处理） */
    public void exit(Player p) {
        Location back = returnPos.remove(p.getUniqueId());
        if (back == null || back.getWorld() == null) {
            World main = Bukkit.getWorlds().isEmpty() ? world() : Bukkit.getWorlds().get(0);
            if (main == null) { p.sendMessage(plugin.TAG + ChatColor.RED + "没有可返回的世界"); return; }
            back = main.getSpawnLocation();
        }
        p.teleport(back);
        p.sendMessage(plugin.TAG + ChatColor.GREEN + "已离开虚空矿场世界");
    }

    /** 出矿场：清空矿内普通物品，仅保留商店兑换物与外部带入物品 */
    private void stripOnLeave(Player p, String reason) {
        int n = plugin.shop.stripNonShopItems(p);
        if (n > 0) {
            p.sendMessage(plugin.TAG + ChatColor.YELLOW + reason + "：已清空 " + n
                    + " 格矿内普通物品，" + ChatColor.GREEN + "商店兑换物与外部带入物品已保留");
        }
    }

    /** 离开虚空世界（含 /rmine back、/rmine exit、其它传送） */
    @EventHandler
    public void onWorldChange(PlayerChangedWorldEvent e) {
        if (!enabled) return;
        Player p = e.getPlayer();
        if (worldName.equals(e.getFrom().getName())) {
            plugin.shop.stashBoundTools(p); // 矿场商店工具离开即寄存，带不出去
            stripOnLeave(p, "离开矿场");
            plugin.shop.restoreOutsideInventory(p); // 归还进入时寄存的来时背包与鞘翅
            removeLeaderboardRow(p);
            returnPos.remove(p.getUniqueId());
            lastInMine.remove(p.getUniqueId());
            veilAdmin.remove(p.getUniqueId());
            veilQueue.remove(p.getUniqueId());
            unlock(p);
            return;
        }
        if (worldName.equals(p.getWorld().getName())) {
            clearMobs(); // 玩家连同坐骑/宠物进入时立刻清除一切生物
            plugin.shop.stashOutsideInventory(p); // 来时背包任意物品与鞘翅寄存，出世界原样归还
            plugin.shop.markInventoryOnEnter(p);
            plugin.shop.restoreBoundTools(p); // 自动归还离开时寄存的矿场工具
            plugin.shop.grantWelcome(p); // 首次进入赠送 200 矿场积分
            veilAdmin.put(p.getUniqueId(), plugin.isAdmin(p));
            refreshVeil(p, !plugin.isAdmin(p));
            updateLeaderboard();
            syncLeaderboardVisibility(p);
        }
        lastInMine.remove(p.getUniqueId());
    }

    /** 加入服务器时已在虚空世界也补发首次赠送积分并归还寄存的矿场工具 */
    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        if (!enabled) return;
        Player p = e.getPlayer();
        if (worldName.equals(p.getWorld().getName())) {
            clearMobs();
            plugin.shop.restoreBoundTools(p);
            plugin.shop.grantWelcome(p);
            veilAdmin.put(p.getUniqueId(), plugin.isAdmin(p));
            refreshVeil(p, !plugin.isAdmin(p));
            updateLeaderboard();
            syncLeaderboardVisibility(p);
        } else {
            plugin.shop.restoreOutsideInventory(p); // 掉线后登录到其他世界也归还来时寄存物品
            removeLeaderboardRow(p);
        }
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        removeLeaderboardRow(e.getPlayer());
    }

    // ==================== 草地层以下放置限制与非 OP 视觉遮蔽 ====================

    /** 非 OP 禁止在草地以下放方块；OP 可自由放置（并对非 OP 客户端继续保持隐藏） */
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onBelowPlace(org.bukkit.event.block.BlockPlaceEvent e) {
        if (!enabled) return;
        Block b = e.getBlockPlaced();
        if (b == null || !worldName.equals(b.getWorld().getName())) return;
        if (b.getY() < PURGE_MIN_Y || b.getY() > PURGE_MAX_Y) return;
        if (b.getY() >= POND_FLOOR_Y && inPondXZ(b.getX(), b.getZ())) return;
        if (!plugin.isAdmin(e.getPlayer())) {
            e.setCancelled(true);
            e.getPlayer().sendMessage(plugin.TAG + ChatColor.YELLOW + "草地层以下已物理清空，仅 OP 可放置方块");
            return;
        }
        hideBelowForOthers(b);
    }

    /** 玩家新收到区块时，非 OP 把该区块草地以下方块显示为空气（只隐藏 OP 新放的方块） */
    @EventHandler(priority = EventPriority.MONITOR)
    public void onChunkLoad(PlayerChunkLoadEvent e) {
        if (!enabled) return;
        Player p = e.getPlayer();
        if (!worldName.equals(p.getWorld().getName())) return;
        if (plugin.isAdmin(p)) return;
        veilChunk(p, e.getChunk(), true);
    }

    /** 对单个客户端隐藏/恢复区块内草地以下方块（仅发视觉包，服务端方块不变） */
    private void veilChunk(Player p, Chunk c, boolean hide) {
        if (!p.isOnline() || !worldName.equals(p.getWorld().getName())) return;
        int bx = c.getX() << 4, bz = c.getZ() << 4;
        Map<Position, BlockData> changes = new HashMap<>();
        for (int lx = 0; lx < 16; lx++) {
            int x = bx + lx;
            boolean pondX = x >= POND_X0 && x <= POND_X1;
            for (int lz = 0; lz < 16; lz++) {
                int z = bz + lz;
                boolean pond = pondX && inPondXZ(x, z);
                for (int y = PURGE_MIN_Y; y <= PURGE_MAX_Y; y++) {
                    if (pond && y >= POND_FLOOR_Y) continue; // 池塘水体/池壁/池底对所有人可见
                    BlockData real = c.getBlock(lx, y, lz).getBlockData();
                    if (real.getMaterial().isAir()) continue;
                    changes.put(Position.block(x, y, z), hide ? AIR_DATA : real);
                }
            }
        }
        if (!changes.isEmpty()) p.sendMultiBlockChange(changes);
    }

    /** 分帧对玩家已收到的全部区块应用/解除遮蔽，避免一次性发送卡顿 */
    private void refreshVeil(Player p, boolean hide) {
        if (!enabled || !p.isOnline() || !worldName.equals(p.getWorld().getName())) return;
        veilQueue.computeIfAbsent(p.getUniqueId(), k -> new ArrayDeque<>()).addAll(p.getSentChunks());
        if (veilTask >= 0) return;
        veilTask = Bukkit.getScheduler().runTaskTimer(plugin, () -> {
            boolean any = false;
            Iterator<Map.Entry<UUID, ArrayDeque<Chunk>>> it = veilQueue.entrySet().iterator();
            while (it.hasNext()) {
                Map.Entry<UUID, ArrayDeque<Chunk>> en = it.next();
                Player pl = Bukkit.getPlayer(en.getKey());
                if (pl == null || !pl.isOnline() || !worldName.equals(pl.getWorld().getName())) {
                    it.remove();
                    continue;
                }
                boolean hideNow = !plugin.isAdmin(pl);
                for (int n = 0; n < 2 && !en.getValue().isEmpty(); n++) {
                    veilChunk(pl, en.getValue().poll(), hideNow);
                    any = true;
                }
                if (en.getValue().isEmpty()) it.remove();
            }
            if (!any) {
                Bukkit.getScheduler().cancelTask(veilTask);
                veilTask = -1;
            }
        }, 1L, 1L).getTaskId();
    }

    /** OP 在草地以下放置方块后，同步给附近非 OP 客户端继续保持隐藏 */
    private void hideBelowForOthers(Block b) {
        if (!enabled || b == null || !worldName.equals(b.getWorld().getName())) return;
        if (b.getY() < PURGE_MIN_Y || b.getY() > PURGE_MAX_Y) return;
        if (b.getY() >= POND_FLOOR_Y && inPondXZ(b.getX(), b.getZ())) return;
        for (Player q : Bukkit.getOnlinePlayers()) {
            if (plugin.isAdmin(q) || !worldName.equals(q.getWorld().getName())) continue;
            if (q.getLocation().distanceSquared(b.getLocation()) > 1024) continue;
            q.sendBlockChange(b.getLocation(), AIR_DATA);
        }
    }

    @EventHandler
    public void onVeilQuit(PlayerQuitEvent e) {
        veilAdmin.remove(e.getPlayer().getUniqueId());
        veilQueue.remove(e.getPlayer().getUniqueId());
    }

    // ==================== 矿场入口动态边界门 ====================

    /** 入口 3 格宽通道的边界格（跳过机器人产出箱，箱子本身即为实心阻挡） */
    private List<Location> gateDoorPositions(Mine m) {
        World w = world();
        if (w == null) return List.of();
        int[] g = gateOf(m);
        int ox = g[0] - g[2], oz = g[1] - g[3];
        int tx = g[4] <= 1 ? 0 : 1, tz = g[4] <= 1 ? 1 : 0;
        List<Location> out = new ArrayList<>();
        for (int s : new int[]{-1, 0, 1}) {
            int x = ox + s * tx, z = oz + s * tz;
            boolean chest = plugin.shop.isBotChest(new Location(w, x, WALK_Y, z));
            for (int y = WALK_Y; y <= fenceTop(m); y++) {
                if (chest && y == WALK_Y) continue; // 保留产出箱，箱子上方用玻璃补齐
                out.add(new Location(w, x, y, z));
            }
        }
        return out;
    }

    /** 玩家是否在某档矿场内（按 XZ 与地面高度判断，覆盖站在矿体顶部但未出封顶的情况） */
    private boolean insideMine(Mine m, Player p) {
        if (p == null || !worldName.equals(p.getWorld().getName())) return false;
        Location l = p.getLocation();
        return l.getBlockX() >= m.minX && l.getBlockX() <= m.maxX
                && l.getBlockZ() >= m.minZ && l.getBlockZ() <= m.maxZ
                && l.getY() >= SURFACE_Y && l.getY() <= roofY(m) + 1;
    }

    /** 门口内侧的离开按钮位置（入口往里一格，紧邻边界，玩家进门即可看到并点击） */
    public Location gateButtonPos(Mine m) {
        World w = world();
        if (w == null) return null;
        int[] g = gateOf(m);
        return new Location(w, g[0] + g[2], WALK_Y, g[1] + g[3]);
    }

    public boolean isGateButton(Block b) {
        if (b == null || !worldName.equals(b.getWorld().getName()) || b.getType() != GATE_BUTTON) return false;
        for (Mine m : plugin.mines.values()) {
            if (!worldName.equals(m.world)) continue;
            Location p = gateButtonPos(m);
            if (p != null && p.getBlockX() == b.getX() && p.getBlockY() == b.getY()
                    && p.getBlockZ() == b.getZ()) return true;
        }
        return false;
    }

    public boolean isGateBlock(Block b) {
        if (b == null || (b.getType() != GATE_BLOCK && b.getType() != Material.GLASS_PANE)
                || !worldName.equals(b.getWorld().getName())) return false;
        for (GateState st : gateStates.values()) {
            for (Location l : st.doorBlocks) {
                if (l.getBlockX() == b.getX() && l.getBlockY() == b.getY()
                        && l.getBlockZ() == b.getZ()) return true;
            }
        }
        return false;
    }

    private GateState state(Mine m) {
        return gateStates.computeIfAbsent(m.id, k -> new GateState());
    }

    private void placeGateButton(World w, GateState st, Mine m) {
        Location bp = gateButtonPos(m);
        if (bp == null) return;
        st.button = bp;
        Block b = w.getBlockAt(bp);
        if (b.getType() == GATE_BUTTON) return;
        if (!b.getType().isAir()) b.setType(Material.AIR, false);
        Switch sw = (Switch) GATE_BUTTON.createBlockData();
        sw.setAttachedFace(FaceAttachable.AttachedFace.FLOOR);
        sw.setFacing(BlockFace.NORTH);
        b.setBlockData(sw, false);
    }

    /** 玩家进入矿场后关闭入口边界并放置离开按钮 */
    private void closeGate(Mine m) {
        World w = world();
        if (w == null) return;
        GateState st = state(m);
        if (!st.closed) {
            st.doorBlocks.clear();
            int[] g = gateOf(m);
            for (Location l : gateDoorPositions(m)) {
                // 门格上若站着玩家，一律轻推到矿场内一格（绝不把人推到门外），避免被封门卡住
                if (l.getBlockY() == WALK_Y) {
                    for (Player q : Bukkit.getOnlinePlayers()) {
                        if (worldName.equals(q.getWorld().getName())
                                && q.getLocation().getBlockX() == l.getBlockX()
                                && q.getLocation().getBlockZ() == l.getBlockZ()
                                && Math.abs(q.getLocation().getY() - WALK_Y) < 2) {
                            Location in = safeInsideSpot(m, q);
                            q.teleport(in);
                            q.setVelocity(new Vector(0, 0, 0));
                            lockedMine.put(q.getUniqueId(), m.id);
                        }
                    }
                }
                Block b = w.getBlockAt(l);
                Material t = b.getType();
                // 除机器人产出箱等商店方块外，门格一律强制填成实心玻璃，不留任何缝
                if (t != Material.CHEST && t != Material.BARREL && t != Material.LECTERN
                        && t != Material.STONE_BUTTON && !plugin.shop.isBotChest(l)) {
                    if (t != GATE_BLOCK) b.setType(GATE_BLOCK, false);
                    st.doorBlocks.add(l);
                }
            }
            st.closed = true;
            st.openedUntil = 0L;
            for (Player p : Bukkit.getOnlinePlayers()) {
                if (insideMine(m, p)) {
                    lockedMine.put(p.getUniqueId(), m.id);
                    p.sendMessage(plugin.TAG + ChatColor.GOLD + "[" + m.id + "档] 已进入矿场，入口边界已封闭"
                            + ChatColor.GRAY + "（点击门口的石头按钮才能出去）");
                }
            }
        }
        placeGateButton(w, st, m);
    }

    /** 矿场内靠近入口的安全落点：按钮旁一格（绝不站到按钮上、也不落到矿场外） */
    private Location safeInsideSpot(Mine m, Player p) {
        World w = world();
        if (w == null) return null;
        Location btn = gateButtonPos(m);
        int[] g = gateOf(m);
        if (btn != null) {
            int[][] offs = {{g[2], g[3]}, {1, 0}, {-1, 0}, {0, 1}, {0, -1}};
            for (int[] o : offs) {
                int x = btn.getBlockX() + o[0], z = btn.getBlockZ() + o[1];
                if (x < m.minX || x > m.maxX || z < m.minZ || z > m.maxZ) continue;
                Block b = w.getBlockAt(x, WALK_Y, z);
                Block foot = w.getBlockAt(x, SURFACE_Y, z);
                if (!b.getType().isSolid() && !b.getType().name().endsWith("_BUTTON")
                        && foot.getType().isSolid()) {
                    return new Location(w, x + 0.5, WALK_Y, z + 0.5);
                }
            }
        }
        return new Location(w, g[0] + g[2] + 0.5, WALK_Y, g[1] + g[3] + 0.5);
    }

    /** 门已关闭期间每秒自愈：任何原因导致门格缺失都立刻补回实心玻璃，并补放按钮 */
    private void ensureGateClosed(Mine m, GateState st) {
        World w = world();
        if (w == null) return;
        for (Location l : gateDoorPositions(m)) {
            Block b = w.getBlockAt(l);
            Material t = b.getType();
            if (t == Material.CHEST || t == Material.BARREL || t == Material.LECTERN
                    || t == Material.STONE_BUTTON || plugin.shop.isBotChest(l)) continue;
            if (t != GATE_BLOCK) {
                b.setType(GATE_BLOCK, false);
                if (!st.doorBlocks.contains(l)) st.doorBlocks.add(l);
            }
        }
        placeGateButton(w, st, m);
    }

    /** 打开入口边界（临时放行或矿场内无人时恢复畅通） */
    private void openGate(Mine m, boolean temp) {
        World w = world();
        GateState st = state(m);
        if (w != null) {
            for (Location l : st.doorBlocks) {
                Block b = w.getBlockAt(l);
                if (b.getType() == GATE_BLOCK || b.getType() == Material.GLASS_PANE) {
                    b.setType(Material.AIR, false);
                }
            }
            if (st.button != null) {
                Block b = w.getBlockAt(st.button);
                if (b.getType() == GATE_BUTTON) b.setType(Material.AIR, false);
            }
        }
        st.doorBlocks.clear();
        st.button = null;
        st.closed = false;
        st.openedUntil = temp ? System.currentTimeMillis() + 1800L : 0L;
    }

    /** 点击矿场门口按钮：开门并把玩家送到入口外草路（可顺手卖矿、取机器人箱子） */
    public boolean leaveMine(Player p, Mine m) {
        World w = world();
        if (w == null || !worldName.equals(p.getWorld().getName())) return false;
        int[] g = gateOf(m);
        openGate(m, true);
        lockedMine.remove(p.getUniqueId());
        buttonExitGrace.put(p.getUniqueId(), System.currentTimeMillis());
        lastInMine.put(p.getUniqueId(), true); // 让 onMove 统一执行一次离场清包
        p.teleport(new Location(w, g[0] - g[2] * 2 + 0.5, WALK_Y, g[1] - g[3] * 2 + 0.5));
        p.setVelocity(new Vector(0, 0, 0));
        p.sendMessage(plugin.TAG + ChatColor.GREEN + "已离开 [" + m.id + "档] 矿场"
                + ChatColor.GRAY + "（入口旁可卖矿/取箱，点中心按钮返回主世界）");
        return true;
    }

    /** OP 使用 /rmine tp、/rmine back、/rmine exit 时解除矿场锁定 */
    public void unlock(Player p) {
        lockedMine.remove(p.getUniqueId());
        buttonExitGrace.remove(p.getUniqueId());
    }

    /** 每秒检查 6 档矿场占用：有人进门立即封门并锁定，无人时自动开门，重置后补放按钮 */
    public void updateGates() {
        if (!enabled || world() == null) return;
        long now = System.currentTimeMillis();
        for (Mine m : plugin.mines.values()) {
            if (!worldName.equals(m.world)) continue;
            boolean inside = false;
            for (Player p : Bukkit.getOnlinePlayers()) {
                if (insideMine(m, p)) {
                    inside = true;
                    lockedMine.put(p.getUniqueId(), m.id);
                }
            }
            GateState st = state(m);
            if (inside) {
                if (!st.closed && now >= st.openedUntil) closeGate(m);
                else if (st.closed) ensureGateClosed(m, st);
            } else if (st.closed) {
                openGate(m, false);
            }
        }
        // 锁定只能由按钮 / OP 命令 / 离开世界解除，绝不因玩家位置变化自动解锁
        lockedMine.entrySet().removeIf(en -> Bukkit.getPlayer(en.getKey()) == null);
        buttonExitGrace.entrySet().removeIf(en -> now - en.getValue() > 3000L);
    }

    public void forget(Player p) {
        lastInMine.remove(p.getUniqueId());
        returnPos.remove(p.getUniqueId());
        buttonExitGrace.remove(p.getUniqueId());
        lockedMine.remove(p.getUniqueId());
    }

    /** 记录玩家进入虚空世界前的位置 */
    public void remember(Player p, Location target) {
        if (worldName.equals(target.getWorld().getName())
                && !worldName.equals(p.getWorld().getName())) {
            returnPos.put(p.getUniqueId(), p.getLocation());
        }
    }

    /** 点矿场门口按钮离开矿场 / 点中心按钮返回主世界 */
    @EventHandler
    public void onExitClick(PlayerInteractEvent e) {
        if (!enabled || e.getClickedBlock() == null) return;
        if (e.getAction() != Action.RIGHT_CLICK_BLOCK) return;
        Block b = e.getClickedBlock();
        if (!worldName.equals(b.getWorld().getName())) return;
        if (isGateButton(b)) {
            for (Mine m : plugin.mines.values()) {
                if (!worldName.equals(m.world)) continue;
                Location bp = gateButtonPos(m);
                if (bp != null && bp.getBlockX() == b.getX() && bp.getBlockY() == b.getY()
                        && bp.getBlockZ() == b.getZ()) {
                    e.setCancelled(true);
                    leaveMine(e.getPlayer(), m);
                    return;
                }
            }
        }
        boolean centerButton = b.getX() == EXIT_BUTTON.getBlockX() && b.getY() == EXIT_BUTTON.getBlockY()
                && b.getZ() == EXIT_BUTTON.getBlockZ() && b.getType().name().endsWith("_BUTTON");
        if (!centerButton) return;
        e.setCancelled(true);
        exit(e.getPlayer());
    }

    /** 虚空世界彻底禁怪 / 禁用一切生物自然生成（蝙蝠、怪物、动物、村民、水生生物等，Java 与基岩版通用） */
    @EventHandler(priority = EventPriority.HIGHEST)
    public void onCreatureSpawn(CreatureSpawnEvent e) {
        if (!enabled) return;
        if (!worldName.equals(e.getLocation().getWorld().getName())) return;
        if ((spawningTimerText || spawningBoardText) && e.getEntityType() == EntityType.ARMOR_STAND) return; // 本插件浮空字
        e.setCancelled(true);
    }

    /** 兜底拦截所有生物实体生成：覆盖外部插件刷怪、刷怪蛋、/summon、骑乘/传送带入等 */
    @EventHandler(priority = EventPriority.HIGHEST)
    public void onAnyEntitySpawn(EntitySpawnEvent e) {
        if (!enabled) return;
        if (!worldName.equals(e.getLocation().getWorld().getName())) return;
        if (!isForbiddenMob(e.getEntity())) return;
        e.setCancelled(true);
    }

    /** 禁止在矿场使用刷怪蛋与刷怪笼，避免白白消耗物品 */
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onSpawnEggUse(PlayerInteractEvent e) {
        if (!enabled) return;
        if (e.getAction() != Action.RIGHT_CLICK_BLOCK && e.getAction() != Action.RIGHT_CLICK_AIR) return;
        if (!worldName.equals(e.getPlayer().getWorld().getName())) return;
        Material m = e.getMaterial();
        if (m != null && (m.name().endsWith("SPAWN_EGG") || m == Material.SPAWNER)) {
            e.setCancelled(true);
            e.getPlayer().sendMessage(plugin.TAG + ChatColor.RED + "矿场世界禁止一切生物，不能使用刷怪蛋或刷怪笼");
        }
    }

    /** 走出矿场边界 / 掉入虚空：清空非商店物品；矿场内锁定期间一律只能点门口按钮出去 */
    @EventHandler(priority = EventPriority.HIGH)
    public void onMove(PlayerMoveEvent e) {
        if (!enabled) return;
        Player p = e.getPlayer();
        boolean inVoid = worldName.equals(p.getWorld().getName());
        // OP 权限变化时即时切换草地以下方块的客户端可见性
        boolean adminNow = plugin.isAdmin(p);
        Boolean adminBefore = veilAdmin.put(p.getUniqueId(), adminNow);
        if (inVoid && adminBefore != null && adminBefore != adminNow) {
            refreshVeil(p, !adminNow);
        }
        Mine at = inVoid ? plugin.mineAt(p.getLocation()) : null;
        // 站在矿体顶部（高于 maxY、但在封顶之下）仍视为在矿场内，避免刚爬上去就被当成离场清空背包
        Integer lockedBefore = lockedMine.get(p.getUniqueId());
        Mine lockBefore = lockedBefore != null ? plugin.mines.get(lockedBefore) : null;
        boolean inMine = at != null || (inVoid && lockBefore != null && insideMine(lockBefore, p));
        Boolean was = lastInMine.get(p.getUniqueId());
        long now = System.currentTimeMillis();

        // 非 OP 掉出草地以下 / 任意方式低于站立层一格：立刻拉回安全点（池塘内允许下到池底游泳）
        if (inVoid && !plugin.isAdmin(p)) {
            Location cur = p.getLocation();
            boolean inPond = inPondXZ(cur.getBlockX(), cur.getBlockZ());
            double minY = inPond ? POND_FLOOR_Y : WALK_Y;
            if (cur.getY() < minY) {
                Location safe = null;
                Integer lk = lockedMine.get(p.getUniqueId());
                Mine lm = lk != null ? plugin.mines.get(lk) : null;
                if (lm != null && cur.getBlockX() >= lm.minX && cur.getBlockX() <= lm.maxX
                        && cur.getBlockZ() >= lm.minZ && cur.getBlockZ() <= lm.maxZ) {
                    safe = safeInsideSpot(lm, p);
                }
                if (safe == null) {
                    World w = p.getWorld();
                    Block foot = w.getBlockAt(SAFE_POS.getBlockX(), SURFACE_Y, SAFE_POS.getBlockZ());
                    if (foot.getType().isAir()) foot.setType(Material.GRASS_BLOCK, false);
                    safe = new Location(w, SAFE_POS.getX(), SAFE_POS.getY(), SAFE_POS.getZ());
                    lastInMine.remove(p.getUniqueId());
                } else {
                    lastInMine.put(p.getUniqueId(), true);
                }
                p.setVelocity(new Vector(0, 0, 0));
                p.setFallDistance(0);
                e.setTo(safe.clone());
                p.teleport(safe);
                Long last = lastRescue.get(p.getUniqueId());
                if (last == null || now - last > 1200L) {
                    lastRescue.put(p.getUniqueId(), now);
                    p.sendMessage(plugin.TAG + ChatColor.YELLOW + "已掉出草地，立刻拉回安全位置"
                            + ChatColor.GRAY + "（OP 不受此限制）");
                }
                return;
            }
        }

        // 进门即时封门并锁定，不等每秒 tick（消除进门到关门之间的空窗期）
        if (at != null && !lockedMine.containsKey(p.getUniqueId())) {
            Long grace = buttonExitGrace.get(p.getUniqueId());
            boolean justLeft = grace != null && now - grace <= 3000L;
            if (!justLeft) {
                GateState st = state(at);
                if (!st.closed && now >= st.openedUntil) { closeGate(at); lockedMine.put(p.getUniqueId(), at.id); }
                else lockedMine.put(p.getUniqueId(), at.id);
            }
        }

        // 入口边界硬锁定：不论从门口、侧面、顶部还是底部，未点按钮一律拉回矿场内
        Integer locked = lockedMine.get(p.getUniqueId());
        if (inVoid && locked != null) {
            Mine lm = plugin.mines.get(locked);
            Long grace = buttonExitGrace.get(p.getUniqueId());
            boolean allowed = grace != null && now - grace <= 3000L;
            if (lm != null && !allowed && !insideMine(lm, p)) {
                Location safe = safeInsideSpot(lm, p);
                p.setVelocity(new Vector(0, 0, 0));
                p.setFallDistance(0);
                if (safe != null) { e.setTo(safe.clone()); p.teleport(safe); }
                else e.setTo(e.getFrom().clone());
                if (!plugin.isAdmin(p) && p.getLocation().getY() < FALL_Y) lastRescue.put(p.getUniqueId(), now);
                p.sendMessage(plugin.TAG + ChatColor.GOLD + "请点击矿场门口的石头按钮才能出去");
                return;
            }
        }
        if (was != null && was && !inMine) stripOnLeave(p, "走出矿场");
        if (inMine) lastInMine.put(p.getUniqueId(), true);
        else lastInMine.remove(p.getUniqueId());

        if (inVoid && !plugin.isAdmin(p) && p.getLocation().getY() < FALL_Y) {
            Long last = lastRescue.get(p.getUniqueId());
            if (last == null || now - last > 2000L) {
                lastRescue.put(p.getUniqueId(), now);
                World w = p.getWorld();
                p.setVelocity(new Vector(0, 0, 0));
                p.setFallDistance(0);
                p.teleport(new Location(w, SAFE_POS.getX(), SAFE_POS.getY(), SAFE_POS.getZ()));
                p.sendMessage(plugin.TAG + ChatColor.YELLOW + "已掉入虚空，安全送回中心草方块平台"
                        + ChatColor.GRAY + "（仅保留商店兑换物与外部带入物品）");
            }
        }
    }
}
