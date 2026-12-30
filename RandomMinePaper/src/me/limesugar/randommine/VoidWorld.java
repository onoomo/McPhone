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
import org.bukkit.block.Sign;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.FaceAttachable;
import io.papermc.paper.event.packet.PlayerChunkLoadEvent;
import io.papermc.paper.math.Position;
import org.bukkit.block.data.type.Switch;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.NamespacedKey;
import org.bukkit.util.Vector;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.CreatureSpawnEvent;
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
    public static final Location EXIT_BLOCK = new Location(null, 0, SURFACE_Y, 8); // 旧版出口箱子位置（重建时清理）
    public static final Location EXIT_BUTTON = new Location(null, 0, WALK_Y, 0);   // 中心返回主世界按钮
    public static final int POND_X0 = 2, POND_X1 = 8, POND_Z0 = -8, POND_Z1 = -2;  // 中心钓鱼池塘（7×7 池沿 + 5×5 水，可下水游泳）
    public static final int POND_WATER_Y0 = SURFACE_Y - 2; // 池水底格 y=62（水深 3 格：62..64）
    public static final int POND_FLOOR_Y = SURFACE_Y - 3;  // 池底沙 y=61，玩家站 y=62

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
    /** 掉入虚空救回的安全落脚点（草平台内有实体方块支撑） */
    public static final Location SAFE_POS = new Location(null, 0.5, WALK_Y, 4.5);
    private final Map<UUID, Long> lastRescue = new HashMap<>();
    /** 非 OP 客户端隐藏草地层以下方块（仅视觉，服务端方块不动，OP 正常可见） */
    private static final int VEIL_MIN_Y = 48;            // 下方支撑结构最低 y=50，留两格余量
    private static final int VEIL_MAX_Y = SURFACE_Y - 1; // 草方块在 y=64，隐藏其下方 y<=63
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
        w.setGameRule(GameRule.KEEP_INVENTORY, true);
        w.setGameRule(GameRule.DO_DAYLIGHT_CYCLE, false);
        w.setGameRule(GameRule.DO_MOB_SPAWNING, false);
        w.setGameRule(GameRule.DO_FIRE_TICK, false);
        w.setGameRule(GameRule.MOB_GRIEFING, false);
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

    /** 生成中心草方块平台、通往 6 档入口的草路、围栏边界与出口方块 */
    public void buildStructures() {
        World w = world();
        if (w == null) return;

        // 0. 清理旧存档向下矿体残留（y=50..64），避免草平台下方悬空石柱
        for (Mine m : plugin.mines.values()) {
            if (!worldName.equals(m.world)) continue;
            for (int x = m.minX; x <= m.maxX; x++) {
                for (int z = m.minZ; z <= m.maxZ; z++) {
                    for (int y = 50; y <= SURFACE_Y; y++) {
                        w.getBlockAt(x, y, z).setType(Material.AIR, false);
                    }
                }
            }
        }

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
        // 清理旧版石砖连接桥残留，统一换成草方块
        int lim = RING_RADIUS + 20;
        for (int x = -lim; x <= lim; x++) {
            for (int z = -lim; z <= lim; z++) {
                Block b = w.getBlockAt(x, SURFACE_Y, z);
                if (b.getType() == Material.STONE_BRICKS) b.setType(Material.GRASS_BLOCK, false);
            }
        }

        // 2. 每档矿场的边界围栏 + 草路（铺进入口内侧 3 格）
        for (int id = 1; id <= RandomMinePaper.MINES; id++) {
            Mine m = plugin.mines.get(id);
            buildMineBorder(w, m);
        }
        // 2.1 按中心平台 + 6 条草路的闭合外沿，一次性补齐整块玻璃护栏与脚下草方块
        fillFenceGaps(w);
        // 2.5 每档矿场最底下一层（y=64）铺石砖地板，禁止挖掘，防止挖穿掉进虚空
        for (Mine m : plugin.mines.values()) {
            if (!worldName.equals(m.world)) continue;
            for (int x = m.minX; x <= m.maxX; x++) {
                for (int z = m.minZ; z <= m.maxZ; z++) {
                    w.getBlockAt(x, SURFACE_Y, z).setType(Material.STONE_BRICKS, false);
                }
            }
        }
        // 清理旧版出口箱子并补回草方块（不能留洞，否则救援落点会再次掉虚空）
        w.getBlockAt(EXIT_BLOCK.getBlockX(), SURFACE_Y, EXIT_BLOCK.getBlockZ()).setType(Material.GRASS_BLOCK, false);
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

        // 清理旧版放在草路入口外的商店方块，避免重复出现
        for (Mine m : plugin.mines.values()) {
            if (!worldName.equals(m.world)) continue;
            int[] g = gateOf(m);
            int outX = g[0] - g[2], outZ = g[1] - g[3];
            int tx = g[4] <= 1 ? 0 : 1, tz = g[4] <= 1 ? 1 : 0;
            for (int[] p : new int[][]{{outX - tx, outZ - tz}, {outX + tx, outZ + tz}}) {
                Block old = w.getBlockAt(p[0], WALK_Y, p[1]);
                if (old.getType() == MineShop.SCORE_BLOCK || old.getType() == MineShop.BUILD_BLOCK) {
                    old.setType(Material.AIR, false);
                }
            }
        }

        // 6 档矿场内部入口两侧的两座商店（讲台 / 木桶）与木桶前一格机器人产出箱
        plugin.shop.relocateBotChests(w);
        plugin.shop.placeShops(w);
        // 中心钓鱼池塘（石砖池沿 + 5×5 三格深静水 + 沙子池底，可下水游泳）
        buildPond(w);
        // 6 条草路中间放纯浮空字倒计时
        buildTimerSigns();
        updateTimerSigns();
        plugin.getLogger().info("虚空世界结构已生成：中心返回按钮 + 草方块平台 + 6 条草路浮空字倒计时 + 6 档向上矿体边界 + 矿场内商店与木桶前产出箱");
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

    /** 旧存档增量升级：扩大池塘并挖深到 3 格，不重置矿体、箱子与积分 */
    public void patchPondV2(World w) {
        if (w == null) return;
        for (int x = POND_X0; x <= POND_X1; x++) {
            for (int z = POND_Z0; z <= POND_Z1; z++) {
                for (int y = POND_FLOOR_Y - 1; y <= WALK_Y; y++) {
                    w.getBlockAt(x, y, z).setType(Material.AIR, false);
                }
            }
        }
        buildPond(w);
        plugin.getLogger().info("中心钓鱼池塘已扩大加深：5×5 三格深水池，可下水游泳（自动水下呼吸 + 回满血）");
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

    /** 清除旧倒计时木牌与旧浮空字，重建 6 个纯浮空倒计时字（无任何方块） */
    public void buildTimerSigns() {
        timerTexts.clear();
        timerTextLocs.clear();
        World w = world();
        if (w == null) return;
        // 先常驻加载 6 个倒计时所在区块，确保存档中的旧浮空字实体能被读到并清理，避免重启后重复生成
        for (int id = 1; id <= RandomMinePaper.MINES; id++) {
            Mine m = plugin.mines.get(id);
            if (m == null || !worldName.equals(m.world)) continue;
            int[] p = timerPos(m);
            try { w.addPluginChunkTicket(p[0] >> 4, p[1] >> 4, plugin); } catch (Exception ignored) {}
        }
        // 清理旧的浮空字实体
        for (Entity e : new ArrayList<>(w.getEntities())) {
            if (e instanceof ArmorStand && e.getPersistentDataContainer().has(timerKey(), PersistentDataType.INTEGER)) {
                e.remove();
            }
        }
        // 清理全图残留的倒计时木牌（含旧版发光/涂蜡/墙挂告示牌）
        for (int x = -70; x <= 70; x++) {
            for (int z = -70; z <= 70; z++) {
                for (int y = SURFACE_Y; y <= SURFACE_Y + 3; y++) {
                    Block b = w.getBlockAt(x, y, z);
                    Object bd = b.getBlockData();
                    if (bd instanceof org.bukkit.block.data.type.Sign || bd instanceof org.bukkit.block.data.type.WallSign) {
                        b.setType(Material.AIR, false);
                    }
                }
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
                    // 主动清掉旧布局残留的入口围栏，保证入口外一格畅通（箱子随后由 placeShops 放置）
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
        // 矿场外圈高墙残留空气一并补齐（门口 3 格留给动态门，不覆盖）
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

    /** 旧存档增补：先清掉旧版断续护栏残片，再按闭合边界重建，避免新旧玻璃拼在一起仍有空缺 */
    public void patchFenceGaps() {
        World w = world();
        if (w == null) return;
        int removed = 0;
        for (int x = -R_OUT - 2; x <= R_OUT + 2; x++) {
            for (int z = -R_OUT - 2; z <= R_OUT + 2; z++) {
                for (int y = WALK_Y; y <= WALK_Y + 1; y++) {
                    Block b = w.getBlockAt(x, y, z);
                    Material t = b.getType();
                    if (t == GATE_BLOCK || t == Material.GLASS_PANE || t == Material.SEA_LANTERN) {
                        b.setType(Material.AIR, false);
                        removed++;
                    }
                }
            }
        }
        for (Mine m : plugin.mines.values()) {
            if (!worldName.equals(m.world)) continue;
            int[] g = gateOf(m);
            double a = Math.atan2(g[1], g[0]);
            int sx = (int) Math.round(Math.cos(a) * (R_OUT - 1));
            int sz = (int) Math.round(Math.sin(a) * (R_OUT - 1));
            int tx = g[0] - g[2], tz = g[1] - g[3];
            boolean alongX = Math.abs(tx - sx) >= Math.abs(tz - sz);
            int steps = Math.max(1, Math.max(Math.abs(tx - sx), Math.abs(tz - sz))) * 2;
            for (int i = 0; i <= steps; i++) {
                int cx = sx + (tx - sx) * i / steps;
                int cz = sz + (tz - sz) * i / steps;
                for (int s = -3; s <= 3; s++) {
                    int fx = alongX ? cx : cx + s;
                    int fz = alongX ? cz + s : cz;
                    if (onMineOuterWall(fx, fz)) continue;
                    for (int y = WALK_Y; y <= WALK_Y + 1; y++) {
                        Block b = w.getBlockAt(fx, y, fz);
                        Material t = b.getType();
                        if (t == GATE_BLOCK || t == Material.GLASS_PANE || t == Material.SEA_LANTERN) {
                            b.setType(Material.AIR, false);
                            removed++;
                        }
                    }
                }
            }
        }
        // 补回中心四角与平台外缘照明柱
        for (int dx : new int[]{-2, 2}) {
            for (int dz : new int[]{-2, 2}) w.getBlockAt(dx, WALK_Y, dz).setType(Material.SEA_LANTERN, false);
        }
        for (int i = 0; i < 6; i++) {
            double ang = Math.toRadians(60.0 * i + 30);
            int lx = (int) Math.round(Math.cos(ang) * (R_OUT - 2));
            int lz = (int) Math.round(Math.sin(ang) * (R_OUT - 2));
            w.getBlockAt(lx, WALK_Y, lz).setType(Material.SEA_LANTERN, false);
        }
        int added = fillFenceGaps(w);
        plugin.getLogger().info("矿场玻璃护栏已补齐空缺：清理旧残片 " + removed + " 格，重建闭合边界 " + added + " 格");
    }

    /** 是否位于任一矿场外圈高墙线上（高墙与动态门不能被修补逻辑清理） */
    private boolean onMineOuterWall(int x, int z) {
        for (Mine m : plugin.mines.values()) {
            if (!worldName.equals(m.world)) continue;
            if (x >= m.minX - 1 && x <= m.maxX + 1 && z >= m.minZ - 1 && z <= m.maxZ + 1
                    && (x == m.minX - 1 || x == m.maxX + 1 || z == m.minZ - 1 || z == m.maxZ + 1)) return true;
        }
        return false;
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

    private boolean nearAnyBridge(int x, int z, int r) {
        for (int id = 1; id <= RandomMinePaper.MINES; id++) {
            Mine m = plugin.mines.get(id);
            int[] g = gateOf(m);
            double a = Math.atan2(g[1], g[0]);
            int sx = (int) Math.round(Math.cos(a) * (R_OUT - 1));
            int sz = (int) Math.round(Math.sin(a) * (R_OUT - 1));
            if (Math.abs(x - sx) <= r && Math.abs(z - sz) <= r) return true;
        }
        return false;
    }

    /** 旧存档兼容：确保所有矿场都从草平台（y=64）向上生成 */
    private boolean normalizeMinesY() {
        int[] heights = {5, 6, 7, 8, 9, 10};
        boolean fixed = false;
        for (Mine m : plugin.mines.values()) {
            int h = m.maxY - m.minY + 1;
            if (h < 3 || h > 32) h = heights[Math.max(0, Math.min(5, m.id - 1))];
            int wantMin = SURFACE_Y + 1;
            int wantMax = wantMin + h - 1;
            if (m.maxY != wantMax || m.minY != wantMin) {
                m.minY = wantMin;
                m.maxY = wantMax;
                fixed = true;
            }
        }
        if (fixed) plugin.persistConfig();
        return fixed;
    }

    /** 首次启用、OP 重建或旧布局修正 */
    public void setup(boolean forceRelocate) {
        if (!enabled) return;
        boolean created = ensureWorld();
        if (created && plugin.getConfig().getBoolean("void-built", false)) {
            created = false; // 存档已经建好结构，本次只是加载世界，走增量修补，避免覆盖箱子与浮空字
        }
        boolean fixedY = false;
        if (created || forceRelocate || !isAllInVoid()) relocateMines();
        else fixedY = normalizeMinesY();
        boolean needBuild = created || forceRelocate || fixedY || !plugin.getConfig().getBoolean("void-built", false);
        World w = world();
        if (!needBuild && w != null && !w.getBlockAt(EXIT_BUTTON).getType().name().endsWith("_BUTTON")) {
            needBuild = true; // 旧版存档缺中心返回按钮，自动重建结构
        }
        if (needBuild) {
            buildStructures();
            plugin.getConfig().set("void-built", true);
            plugin.getConfig().set("void-floor-v2", true);
            plugin.getConfig().set("void-floating-text-v1", true);
            plugin.getConfig().set("void-chest-at-barrel-v1", true);
            plugin.getConfig().set("void-gate-v2", true);
            plugin.getConfig().set("void-glass-block-v1", true);
            plugin.getConfig().set("void-fence-gaps-v1", true);
            plugin.getConfig().set("void-pond-v1", true);
            plugin.getConfig().set("void-pond-v2", true);
            plugin.persistConfig();
            if (fixedY) {
                for (Mine m : plugin.mines.values()) plugin.queueReset(m, false, "修正矿场向上生成");
            }
        } else {
            if (!plugin.getConfig().getBoolean("void-floor-v2", false)) {
                // 旧存档定向修补：铺石砖底板、补中心洞、修倒计时与机器人箱子，不重置正在挖的矿体
                patchVoidWorld();
                plugin.getConfig().set("void-floor-v2", true);
                plugin.persistConfig();
            }
            if (!plugin.getConfig().getBoolean("void-floating-text-v1", false)) {
                // 旧存档：去掉木牌，换成纯浮空字倒计时
                buildTimerSigns();
                updateTimerSigns();
                plugin.getConfig().set("void-floating-text-v1", true);
                plugin.persistConfig();
            }
            if (!plugin.getConfig().getBoolean("void-chest-at-barrel-v1", false)) {
                // 旧存档：产出箱搬到木桶前一格，连同箱内矿物与机器人物品一起迁移
                plugin.shop.relocateBotChests(w);
                plugin.getConfig().set("void-chest-at-barrel-v1", true);
                plugin.persistConfig();
            }
            if (!plugin.getConfig().getBoolean("void-gate-v2", false)) {
                // 旧存档：外圈高墙封闭 + 门口旁补草方块，不重置矿体与箱子
                patchGateStructures();
                plugin.getConfig().set("void-gate-v2", true);
                plugin.persistConfig();
            }
            if (!plugin.getConfig().getBoolean("void-gate-v3", false)) {
                // 旧存档：清理门格残留玻璃板，避免旧版门块卡住入口或留下缝隙
                patchGateV3();
                plugin.getConfig().set("void-gate-v3", true);
                plugin.persistConfig();
            }
            if (!plugin.getConfig().getBoolean("void-roof-v1", false)) {
                // 旧存档：给 6 档矿场补实心玻璃顶，防止爬到矿体顶部翻出/被误判离场清空
                patchRoofs();
                plugin.getConfig().set("void-roof-v1", true);
                plugin.persistConfig();
            }
            if (!plugin.getConfig().getBoolean("void-glass-block-v1", false)) {
                // 旧存档：所有玻璃板统一换成整块玻璃块（完整碰撞箱，防玩家误以为能从缝里出去）
                patchGlassBlocks();
                plugin.getConfig().set("void-glass-block-v1", true);
                plugin.persistConfig();
            }
            if (!plugin.getConfig().getBoolean("void-fence-gaps-v1", false)) {
                // 旧存档：按闭合边界补齐中心平台/草路的玻璃护栏空缺与草路脚下空洞
                patchFenceGaps();
                plugin.getConfig().set("void-fence-gaps-v1", true);
                plugin.persistConfig();
            }
            // 旧存档补放中心工具升级台与渔获收购桶（幂等，不覆盖已有商店与箱子）
            plugin.shop.placeShops(w);
            if (!plugin.getConfig().getBoolean("void-pond-v1", false)) {
                // 旧存档：增补中心钓鱼池塘与工具商店钓竿
                buildPond(w);
                plugin.shop.ensureFishingRod();
                plugin.getLogger().info("矿场中心钓鱼池塘已建成：手持钓竿抛竿钓鱼，池塘旁炼药锅卖渔获");
                plugin.getConfig().set("void-pond-v1", true);
                plugin.persistConfig();
            }
            if (!plugin.getConfig().getBoolean("void-pond-v2", false)) {
                // 旧存档：池塘扩大加深到可游泳，不影响矿体、箱子与积分
                patchPondV2(w);
                plugin.getConfig().set("void-pond-v2", true);
                plugin.persistConfig();
            }
        }
    }

    /** 旧存档补顶：不重置矿体、箱子与浮空字，只在外圈高墙上方铺玻璃盖 */
    public void patchRoofs() {
        World w = world();
        if (w == null) return;
        for (Mine m : plugin.mines.values()) {
            if (!worldName.equals(m.world)) continue;
            buildMineRoof(w, m);
        }
        plugin.getLogger().info("矿场虚空世界已补封顶：6 档矿场顶部已用实心玻璃封闭");
    }

    /** 旧存档加固：把全世界残留的玻璃板全部换成整块玻璃块（完整碰撞箱，消除薄板缝与基岩版穿板） */
    public void patchGlassBlocks() {
        World w = world();
        if (w == null) return;
        int maxAbs = 0, maxY = WALK_Y + 2;
        for (Mine m : plugin.mines.values()) {
            if (!worldName.equals(m.world)) continue;
            maxAbs = Math.max(maxAbs, Math.max(Math.abs(m.minX - 1), Math.max(Math.abs(m.maxX + 1),
                    Math.max(Math.abs(m.minZ - 1), Math.abs(m.maxZ + 1)))));
            maxY = Math.max(maxY, roofY(m));
        }
        int changed = 0;
        for (int x = -maxAbs; x <= maxAbs; x++) {
            for (int z = -maxAbs; z <= maxAbs; z++) {
                for (int y = WALK_Y; y <= maxY; y++) {
                    Block b = w.getBlockAt(x, y, z);
                    if (b.getType() == Material.GLASS_PANE) {
                        b.setType(GATE_BLOCK, false);
                        changed++;
                    }
                }
            }
        }
        plugin.getLogger().info("矿场边界已加固：玻璃板全部换成整块玻璃块（共 " + changed + " 格）");
    }

    /** 清理旧版门口残留玻璃板（箱子保留），新版门块由动态门系统按需生成 */
    private void patchGateV3() {
        World w = world();
        if (w == null) return;
        for (Mine m : plugin.mines.values()) {
            if (!worldName.equals(m.world)) continue;
            for (Location l : gateDoorPositions(m)) {
                Block b = w.getBlockAt(l);
                Material t = b.getType();
                if (t == Material.GLASS_PANE || t == GATE_BLOCK) b.setType(Material.AIR, false);
            }
        }
    }

    /** 旧存档加固：矿场外圈升到矿体高度 +2，脚下补草方块，消除任何可绕出的缝隙 */
    public void patchGateStructures() {
        World w = world();
        if (w == null) return;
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
                    Block foot = w.getBlockAt(x, SURFACE_Y, z);
                    if (foot.getType().isAir()) foot.setType(Material.GRASS_BLOCK, false);
                    boolean gate = (side == 0) ? (x == bx0 && Math.abs(z - gateZ) <= 1)
                            : (side == 1) ? (x == bx1 && Math.abs(z - gateZ) <= 1)
                            : (side == 2) ? (z == bz0 && Math.abs(x - gateX) <= 1)
                            : (z == bz1 && Math.abs(x - gateX) <= 1);
                    if (gate) continue; // 门口 3 格由动态门系统维护，不覆盖箱子与门
                    boolean corner = (x == bx0 || x == bx1) && (z == bz0 || z == bz1);
                    Material mat = (corner || (x + z) % 6 == 0) ? Material.SEA_LANTERN : GATE_BLOCK;
                    for (int y = WALK_Y; y <= top; y++) {
                        Block b = w.getBlockAt(x, y, z);
                        Material t = b.getType();
                        if (t.isAir() || t == Material.GLASS_PANE || t == Material.SEA_LANTERN) {
                            b.setType(mat, false);
                        }
                    }
                }
            }
        }
    }

    /** 旧存档增量修补：不重建矿体，只补底层石砖、救援落点、倒计时与箱子 */
    public void patchVoidWorld() {
        World w = world();
        if (w == null) return;
        // 补中心救援点附近的洞
        w.getBlockAt(EXIT_BLOCK.getBlockX(), SURFACE_Y, EXIT_BLOCK.getBlockZ()).setType(Material.GRASS_BLOCK, false);
        Block foot = w.getBlockAt(SAFE_POS.getBlockX(), SURFACE_Y, SAFE_POS.getBlockZ());
        if (foot.getType().isAir()) foot.setType(Material.GRASS_BLOCK, false);
        // 每档矿场最底下一层铺石砖，禁止挖掘
        for (Mine m : plugin.mines.values()) {
            if (!worldName.equals(m.world)) continue;
            for (int x = m.minX; x <= m.maxX; x++) {
                for (int z = m.minZ; z <= m.maxZ; z++) {
                    w.getBlockAt(x, SURFACE_Y, z).setType(Material.STONE_BRICKS, false);
                }
            }
        }
        // 去掉木牌，改为纯浮空字倒计时
        buildTimerSigns();
        updateTimerSigns();
        // 迁移并放置机器人产出箱子（木桶前一格）
        plugin.shop.relocateBotChests(w);
        plugin.shop.placeShops(w);
        patchGateStructures();
        plugin.getLogger().info("矿场虚空世界已增量修补：石砖底板 + 安全落点 + 浮空字倒计时 + 机器人产出箱 + 外圈封闭高墙");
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
            stripOnLeave(p, "离开矿场");
            returnPos.remove(p.getUniqueId());
            lastInMine.remove(p.getUniqueId());
            veilAdmin.remove(p.getUniqueId());
            veilQueue.remove(p.getUniqueId());
            unlock(p);
            return;
        }
        if (worldName.equals(p.getWorld().getName())) {
            plugin.shop.markInventoryOnEnter(p); // 给外部世界带入物品打标，与其他插件背包隔离
            plugin.shop.grantWelcome(p); // 首次进入赠送 200 矿场积分
            veilAdmin.put(p.getUniqueId(), plugin.isAdmin(p));
            refreshVeil(p, !plugin.isAdmin(p));
        }
        lastInMine.remove(p.getUniqueId());
    }

    /** 加入服务器时已在虚空世界也补发首次赠送积分并标记外部物品 */
    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        if (!enabled) return;
        Player p = e.getPlayer();
        if (worldName.equals(p.getWorld().getName())) {
            plugin.shop.markInventoryOnEnter(p);
            plugin.shop.grantWelcome(p);
            veilAdmin.put(p.getUniqueId(), plugin.isAdmin(p));
            refreshVeil(p, !plugin.isAdmin(p));
        }
    }

    // ==================== 非 OP 草地以下视觉遮蔽 ====================

    /** 玩家新收到区块时，非 OP 立刻把该区块草地以下方块显示为空气 */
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
        World w = p.getWorld();
        int bx = c.getX() << 4, bz = c.getZ() << 4;
        Map<Position, BlockData> changes = new HashMap<>();
        for (int x = bx; x < bx + 16; x++) {
            for (int z = bz; z < bz + 16; z++) {
                for (int y = VEIL_MIN_Y; y <= VEIL_MAX_Y; y++) {
                    // 池塘水体、池壁与池底对非 OP 保持可见，保证能正常下水游泳
                    if (y >= POND_FLOOR_Y && inPondXZ(x, z)) continue;
                    BlockData real = w.getBlockAt(x, y, z).getBlockData();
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
                for (int n = 0; n < 4 && !en.getValue().isEmpty(); n++) {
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

    /** OP 在草地以下改动方块后，同步给附近非 OP 客户端继续保持隐藏 */
    private void hideBelowForOthers(Block b) {
        if (!enabled || b == null || !worldName.equals(b.getWorld().getName())) return;
        if (b.getY() < VEIL_MIN_Y || b.getY() > VEIL_MAX_Y) return;
        if (b.getY() >= POND_FLOOR_Y && inPondXZ(b.getX(), b.getZ())) return;
        for (Player q : Bukkit.getOnlinePlayers()) {
            if (plugin.isAdmin(q) || !worldName.equals(q.getWorld().getName())) continue;
            if (q.getLocation().distanceSquared(b.getLocation()) > 1024) continue;
            q.sendBlockChange(b.getLocation(), AIR_DATA);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBelowPlace(org.bukkit.event.block.BlockPlaceEvent e) {
        hideBelowForOthers(e.getBlockPlaced());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBelowBreak(org.bukkit.event.block.BlockBreakEvent e) {
        hideBelowForOthers(e.getBlock());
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

    /** 玩家是否可能被封在某档矿场的门口（外圈 1 格内也算，防止贴着门缝溜走） */
    private boolean inMineZone(Mine m, Location loc) {
        if (loc == null || !worldName.equals(loc.getWorld().getName())
                || loc.getY() < SURFACE_Y) return false;
        return loc.getBlockX() >= m.minX - 1 && loc.getBlockX() <= m.maxX + 1
                && loc.getBlockZ() >= m.minZ - 1 && loc.getBlockZ() <= m.maxZ + 1;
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

    /** 点矿场门口按钮离开矿场 / 点中心按钮返回主世界（兼容旧版出口箱子） */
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
        boolean oldChest = b.getX() == EXIT_BLOCK.getBlockX() && b.getY() == SURFACE_Y
                && b.getZ() == EXIT_BLOCK.getBlockZ() && b.getType() == Material.ENDER_CHEST;
        if (!centerButton && !oldChest) return;
        e.setCancelled(true);
        exit(e.getPlayer());
    }

    /** 虚空世界彻底禁怪 / 禁用一切生物生成（Java 与基岩版通用） */
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onCreatureSpawn(CreatureSpawnEvent e) {
        if (!enabled) return;
        if (!worldName.equals(e.getLocation().getWorld().getName())) return;
        if (spawningTimerText) return; // 本插件浮空倒计时字，不算刷怪
        e.setCancelled(true);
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
                // 确保安全落脚点脚下有实心草方块，避免旧存档缺块导致反复掉落刷屏
                Block foot = w.getBlockAt(SAFE_POS.getBlockX(), SURFACE_Y, SAFE_POS.getBlockZ());
                if (foot.getType().isAir()) foot.setType(Material.GRASS_BLOCK, false);
                p.setVelocity(new Vector(0, 0, 0));
                p.setFallDistance(0);
                p.teleport(new Location(w, SAFE_POS.getX(), SAFE_POS.getY(), SAFE_POS.getZ()));
                p.sendMessage(plugin.TAG + ChatColor.YELLOW + "已掉入虚空，安全送回中心草方块平台"
                        + ChatColor.GRAY + "（仅保留商店兑换物与外部带入物品）");
            }
        }
    }
}
