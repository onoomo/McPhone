package me.limesugar.randommine;

import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;

import java.io.File;
import java.util.*;

/**
 * RandomMinePaper —— 6 档尺寸随机矿场（小型 → 巨型），Paper 26.4 / 互通服（Java + Geyser 基岩）通用。
 * 三种出矿模式：随机分布 / 指定一种矿物 / 每隔一段时间刷新一种矿物。
 * OP 可随时重置，也可按档位设置自动重置周期。
 */
public class RandomMinePaper extends JavaPlugin implements Listener, TabCompleter {

    public static final String TAG = ChatColor.AQUA + "[随机矿场] " + ChatColor.RESET;
    public static final String PERM_ADMIN = "randommine.admin";
    public static final int MINES = 6;

    public final Map<Integer, Mine> mines = new LinkedHashMap<>();
    public boolean autoResetEnabled = true;
    public boolean allowPlace = false;
    public boolean resetOnStart = false;
    public int batchPerTick = 3000;
    public Material adminTool = Material.STICK;
    public MineShop shop = new MineShop(this);
    public VoidWorld voidWorld = new VoidWorld(this);
    public MineBot bots = new MineBot(this);
    public IsolationShield shield = new IsolationShield(this);
    public MineFishing fishing = new MineFishing(this);

    private final Deque<ResetJob> queue = new ArrayDeque<>();
    private final Set<Integer> pending = new HashSet<>();
    private final Map<String, Boolean> reminded = new HashMap<>();
    private final Map<UUID, Selection> selections = new HashMap<>();
    private final Map<UUID, Long> outsideWarn = new HashMap<>();
    private BukkitTask tickTask;
    private BukkitTask batchTask;
    private File configFile;

    @Override
    public void onEnable() {
        configFile = new File(getDataFolder(), "config.yml");
        if (!configFile.exists()) {
            getDataFolder().mkdirs();
            for (int i = 1; i <= MINES; i++) {
                mines.put(i, Mine.defaults(i));
            }
            persistConfig();
            getLogger().info("已生成 6 档随机矿场默认配置 config.yml");
        }
        loadConfig();
        voidWorld.load();
        getCommand("rmine").setExecutor(this);
        getCommand("rmine").setTabCompleter(this);
        Bukkit.getPluginManager().registerEvents(this, this);
        Bukkit.getPluginManager().registerEvents(shop, this);
        Bukkit.getPluginManager().registerEvents(voidWorld, this);
        Bukkit.getPluginManager().registerEvents(bots, this);
        Bukkit.getPluginManager().registerEvents(shield, this);
        Bukkit.getPluginManager().registerEvents(fishing, this);
        fishing.start();

        tickTask = Bukkit.getScheduler().runTaskTimer(this, this::tick, 20L, 20L);
        batchTask = Bukkit.getScheduler().runTaskTimer(this, this::batch, 1L, 1L);

        boolean first = !getConfig().getBoolean("initialized", false);
        if (voidWorld.enabled) {
            voidWorld.setup(false);
        } else if (first && Bukkit.getWorld(mines.get(1).world) == null && !Bukkit.getWorlds().isEmpty()) {
            String defWorld = Bukkit.getWorlds().get(0).getName();
            getLogger().info("默认矿场世界未加载，自动切换到当前主世界: " + defWorld);
            for (Mine m : mines.values()) m.world = defWorld;
        }
        if (first || resetOnStart) {
            Bukkit.getScheduler().runTaskLater(this, () -> {
                for (Mine m : mines.values()) queueReset(m, false, "初始化矿场");
                getConfig().set("initialized", true);
                persistConfig();
            }, 20L);
        }
        // 开服宽限：停机期间错过的定时重置/轮换不在开服瞬间补触发，
        // 否则每次重启第 1 秒都会重置全部矿场并把机器人收回箱子（看起来像被清空）
        long boot = System.currentTimeMillis();
        boolean fixTime = false;
        for (Mine m : mines.values()) {
            if (m.autoResetSeconds > 0
                    && (m.lastReset <= 0L || boot - m.lastReset >= m.autoResetSeconds * 1000L)) {
                m.lastReset = boot;
                fixTime = true;
            }
            if (m.mode == Mine.Mode.ROTATE && (m.nextRotate <= 0L || boot >= m.nextRotate)) {
                m.nextRotate = boot + m.rotateSeconds * 1000L;
                fixTime = true;
            }
        }
        bots.load(getConfig().getConfigurationSection("bots"));
        if (fixTime) persistConfig();
        getLogger().info("RandomMinePaper 已启用：6 档尺寸矿场，自动重置="
                + (autoResetEnabled ? "开" : "关") + "，已加载机器人 " + bots.bots.size() + " 台");
    }

    @Override
    public void onDisable() {
        if (tickTask != null) tickTask.cancel();
        if (batchTask != null) batchTask.cancel();
        queue.clear();
        pending.clear();
        selections.clear();
        persistConfig(); // 保存机器人挖矿累计与待领取积分
    }

    /** OP 选区状态：pickOne=点一格按档位尺寸生成，否则两点框选 */
    private static class Selection {
        final int mineId;
        final boolean pickOne;
        Location first;
        final long expire;
        Selection(int mineId, boolean pickOne) {
            this.mineId = mineId;
            this.pickOne = pickOne;
            this.expire = System.currentTimeMillis() + 5 * 60 * 1000L;
        }
    }

    private void loadConfig() {
        reloadConfig();
        autoResetEnabled = getConfig().getBoolean("auto-reset-enabled", true);
        allowPlace = getConfig().getBoolean("allow-place-in-mine", false);
        resetOnStart = getConfig().getBoolean("reset-on-start", false);
        batchPerTick = Math.max(200, getConfig().getInt("batch-per-tick", 3000));
        String toolName = getConfig().getString("admin-tool", "STICK");
        if (toolName != null) {
            Material tool = Material.matchMaterial(toolName.trim().toUpperCase(Locale.ROOT));
            if (tool != null && tool.isItem()) adminTool = tool;
        }
        shop.load(getConfig().getConfigurationSection("shop"));
        shield.load(getConfig().getConfigurationSection("void-world.isolation"));
        mines.clear();
        ConfigurationSection ms = getConfig().getConfigurationSection("mines");
        for (int i = 1; i <= MINES; i++) {
            Mine m = Mine.defaults(i);
            if (ms != null && ms.getConfigurationSection(String.valueOf(i)) != null) {
                m.load(ms.getConfigurationSection(String.valueOf(i)));
            }
            mines.put(i, m);
        }
    }

    public void persistConfig() {
        try {
            persistConfigToFile();
        } catch (Exception ex) {
            getLogger().warning("保存配置失败: " + ex.getMessage());
        }
    }

    public void persistShop() { persistConfig(); }

    private void persistConfigToFile() {
        YamlConfiguration y = new YamlConfiguration();
        y.set("auto-reset-enabled", autoResetEnabled);
        y.set("allow-place-in-mine", allowPlace);
        y.set("reset-on-start", resetOnStart);
        y.set("batch-per-tick", batchPerTick);
        y.set("admin-tool", adminTool.name());
        ConfigurationSection vw = y.createSection("void-world");
        voidWorld.save(vw);
        shield.save(vw.createSection("isolation"));
        y.set("void-built", getConfig().getBoolean("void-built", false));
        ConfigurationSection sh = y.createSection("shop");
        shop.save(sh);
        ConfigurationSection bt = y.createSection("bots");
        bots.save(bt);
        y.set("initialized", getConfig().getBoolean("initialized", false));
        ConfigurationSection ms = y.createSection("mines");
        for (Map.Entry<Integer, Mine> e : mines.entrySet()) {
            ConfigurationSection s = ms.createSection(String.valueOf(e.getKey()));
            e.getValue().save(s);
        }
        try {
            y.save(configFile);
        } catch (Exception ex) {
            getLogger().warning("写入 config.yml 失败: " + ex.getMessage());
        }
    }

    /** 每秒：自动重置、轮换矿物、倒计时提示 */
    private void tick() {
        long now = System.currentTimeMillis();
        for (Mine m : mines.values()) {
            if (!m.enabled) continue;
            boolean changed = false;
            if (m.mode == Mine.Mode.ROTATE && now >= m.nextRotate && !pending.contains(m.id)) {
                Material ore = m.nextRotateOre();
                queueReset(m, true, "轮换矿物 → " + Mine.cnName(ore));
                changed = true;
            }
            if (autoResetEnabled && m.autoResetSeconds > 0
                    && now - m.lastReset >= m.autoResetSeconds * 1000L && !pending.contains(m.id)) {
                queueReset(m, true, "到达定时重置");
                changed = true;
            }
            if (changed) continue;
            if (autoResetEnabled && m.autoResetSeconds > 0) {
                long left = m.remainResetMillis(now) / 1000;
                for (int mark : new int[]{60, 30, 10}) {
                    String key = m.id + ":" + mark;
                    if (left == mark && !reminded.containsKey(key)) {
                        reminded.put(key, true);
                        notifyNear(m, ChatColor.YELLOW + "[" + m.id + "档 " + m.name + "] "
                                + mark + " 秒后自动重置矿场，请尽快挖完!");
                    }
                }
            }
        }
        bots.tick();
        voidWorld.clearMobs(); // 每秒清扫漏网生物（蝙蝠、动物、怪物、坐骑宠物等）
        voidWorld.updateTimerSigns();
        voidWorld.updateLeaderboard();
        voidWorld.updateGates();
    }

    /** 每 tick：分批写入方块，防止卡服 */
    private void batch() {
        ResetJob job = queue.peek();
        if (job == null) return;
        World w = Bukkit.getWorld(job.mine.world);
        if (w == null) {
            queue.poll();
            pending.remove(job.mine.id);
            return;
        }
        int end = Math.min(job.cells.size(), job.index + batchPerTick);
        Location botChest = shop.botChestPos(job.mine);
        for (int i = job.index; i < end; i++) {
            Mine.Cell c = job.cells.get(i);
            Block b = w.getBlockAt(c.x, c.y, c.z);
            // 机器人产出箱及其库存必须跨矿场重置保留
            if (botChest != null && c.x == botChest.getBlockX() && c.y == botChest.getBlockY()
                    && c.z == botChest.getBlockZ() && b.getType() == MineShop.BOT_CHEST) continue;
            if (!c.force && !job.mine.replaceable(b.getType())) continue; // 保护已有建筑 / 基岩 / 照明；商店格强制生成
            c.apply(w);
        }
        job.index = end;
        if (job.index >= job.cells.size()) {
            queue.poll();
            pending.remove(job.mine.id);
            long now = System.currentTimeMillis();
            job.mine.lastReset = now;
            if (job.mine.mode == Mine.Mode.ROTATE) {
                job.mine.nextRotate = now + job.mine.rotateSeconds * 1000L;
            }
            reminded.keySet().removeIf(k -> k.startsWith(job.mine.id + ":"));
            if (job.broadcast) {
                String extra = job.reason == null ? "" : ChatColor.GRAY + " (" + job.reason + ")";
                notifyNear(job.mine, ChatColor.GREEN + "[" + job.mine.id + "档] 矿场已重置！" + extra);
            }
            persistConfig();
        }
    }

    public void queueReset(Mine m, boolean broadcast, String reason) {
        if (pending.contains(m.id)) return;
        World w = Bukkit.getWorld(m.world);
        if (w == null) return;
        pending.add(m.id);
        bots.recallToChest(m, reason); // 重置前先把机器人收回产出箱，防止被新矿体覆盖丢失
        List<Mine.Cell> cells = m.plan();
        cells.addAll(shop.shopCells(m));
        queue.add(new ResetJob(m, cells, broadcast, reason));
    }

    public void notifyNear(Mine m, String msg) {
        for (Player p : Bukkit.getOnlinePlayers()) {
            Location l = p.getLocation();
            if (!m.world.equals(l.getWorld().getName())) continue;
            int cx = (m.minX + m.maxX) / 2;
            int cz = (m.minZ + m.maxZ) / 2;
            if (Math.abs(l.getBlockX() - cx) <= (m.maxX - m.minX) / 2 + 12
                    && Math.abs(l.getBlockZ() - cz) <= (m.maxZ - m.minZ) / 2 + 12
                    && l.getBlockY() >= m.minY - 10 && l.getBlockY() <= m.maxY + 16) {
                p.sendMessage(TAG + msg);
            }
        }
    }

    private static class ResetJob {
        final Mine mine;
        final List<Mine.Cell> cells;
        final boolean broadcast;
        final String reason;
        int index = 0;
        ResetJob(Mine mine, List<Mine.Cell> cells, boolean broadcast, String reason) {
            this.mine = mine; this.cells = cells;
            this.broadcast = broadcast; this.reason = reason;
        }
    }

    // ==================== 命令 ====================

    @Override
    public boolean onCommand(CommandSender s, Command cmd, String label, String[] a) {
        String sub = a.length == 0 ? "menu" : a[0].toLowerCase(Locale.ROOT);
        if (sub.equals("help") || sub.equals("?")) {
            sendHelp(s);
            return true;
        }
        if (sub.equals("menu") || sub.equals("gui")) {
            if (!(s instanceof Player)) { s.sendMessage("仅玩家可使用菜单"); return true; }
            openMenu((Player) s);
            return true;
        }
        if (sub.equals("back")) {
            if (!(s instanceof Player)) { s.sendMessage("仅玩家可传送"); return true; }
            Location back = Mine.BACK.remove(((Player) s).getUniqueId());
            if (back == null) { s.sendMessage(TAG + ChatColor.RED + "没有可返回的位置"); return true; }
            voidWorld.unlock((Player) s);
            ((Player) s).teleport(back);
            s.sendMessage(TAG + ChatColor.GREEN + "已返回传送前位置");
            return true;
        }
        if (sub.equals("info") || sub.equals("list")) {
            if (a.length >= 2) {
                Mine m = mineOf(s, a[1]);
                if (m == null) return true;
                s.sendMessage(m.statusLine(System.currentTimeMillis()));
                s.sendMessage(ChatColor.GRAY + "  区域: " + m.world + " " + m.minX + "," + m.minY + "," + m.minZ
                        + " ~ " + m.maxX + "," + m.maxY + "," + m.maxZ + "  基底: " + Mine.cnName(m.base));
                s.sendMessage(ChatColor.GRAY + "  矿物池: " + poolText(m));
            } else {
                s.sendMessage(TAG + ChatColor.BOLD + "===== 6 档尺寸矿场 =====");
                for (Mine m : mines.values()) s.sendMessage(m.statusLine(System.currentTimeMillis()));
            }
            return true;
        }
        if (sub.equals("check")) {
            Mine m = mineOf(s, a.length >= 2 ? a[1] : null);
            if (m == null) return true;
            World w = Bukkit.getWorld(m.world);
            if (w == null) { s.sendMessage(TAG + ChatColor.RED + "世界 " + m.world + " 未加载"); return true; }
            Map<Material, Integer> count = new LinkedHashMap<>();
            int total = 0;
            for (int x = m.minX; x <= m.maxX; x++)
                for (int y = m.minY; y <= m.maxY; y++)
                    for (int z = m.minZ; z <= m.maxZ; z++) {
                        Material t = w.getBlockAt(x, y, z).getType();
                        if (Mine.ALL_ORES.contains(t)) {
                            count.merge(t, 1, Integer::sum);
                            total++;
                        }
                    }
            s.sendMessage(TAG + ChatColor.AQUA + "[" + m.id + "档] 实际矿物 " + total + " 块 / "
                    + m.volume() + " 格，种类 " + count.size());
            StringBuilder sb = new StringBuilder();
            for (Map.Entry<Material, Integer> e : count.entrySet()) {
                if (sb.length() > 0) sb.append(ChatColor.GRAY + ", ");
                sb.append(ChatColor.AQUA).append(Mine.cnName(e.getKey()))
                        .append(ChatColor.WHITE).append("×").append(e.getValue());
            }
            if (sb.length() > 0) s.sendMessage(sb.toString());
            return true;
        }
        if (sub.equals("tp")) {
            if (!(s instanceof Player)) { s.sendMessage("仅玩家可传送"); return true; }
            Mine m = mineOf(s, a.length >= 2 ? a[1] : null);
            if (m == null) return true;
            World w = Bukkit.getWorld(m.world);
            if (w == null) { s.sendMessage(TAG + ChatColor.RED + "世界 " + m.world + " 未加载"); return true; }
            Player p = (Player) s;
            Mine.BACK.put(p.getUniqueId(), p.getLocation());
            voidWorld.remember(p, m.spawn(w));
            voidWorld.unlock(p);
            p.teleport(m.spawn(w));
            p.sendMessage(TAG + ChatColor.GREEN + "已传送至 " + m.name + "  尺寸 " + m.sizeText());
            p.sendMessage(ChatColor.GRAY + "  模式: " + m.mode.cn() + " | " + currentText(m) + " | /rmine back 返回");
            return true;
        }
        if (!isAdmin(s)) {
            s.sendMessage(TAG + ChatColor.RED + "需要 OP 权限管理矿场");
            return true;
        }
        if (sub.equals("wand") || sub.equals("tool")) {
            if (!(s instanceof Player)) { s.sendMessage("仅玩家可领取管理杖"); return true; }
            Player p = (Player) s;
            ItemStack wand = item(adminTool,
                    ChatColor.GOLD + "✦ 随机矿场管理杖 (OP)",
                    ChatColor.WHITE + "手持点方块即可操作，手机全程点选，无需输命令",
                    ChatColor.AQUA + "点非矿场方块 → 选 1-6 档并定区域",
                    ChatColor.YELLOW + "点矿场方块 → 打开该档管理菜单",
                    ChatColor.GREEN + "选档后: 轻点=点一格生成 / 长按=两点框选",
                    ChatColor.GRAY + "潜行+长按矿场方块 → 立即重置（电脑端）",
                    ChatColor.GRAY + "/rmine cancel 取消选区");
            shop.markShopItem(wand);
            p.getInventory().addItem(wand);
            p.sendMessage(TAG + ChatColor.GREEN + "已发放矿场管理杖（" + Mine.cnName(adminTool)
                    + "），手持直接点方块即可操作");
            return true;
        }
        if (sub.equals("shop")) {
            if (!isAdmin(s)) { s.sendMessage(TAG + ChatColor.RED + "需要 OP 权限管理商店"); return true; }
            return shop.command(s, a);
        }
        if (sub.equals("points")) {
            if (!(s instanceof Player)) { s.sendMessage("仅玩家可查询积分"); return true; }
            Player p = (Player) s;
            if (!voidWorld.enabled || !voidWorld.worldName.equals(p.getWorld().getName())) {
                p.sendMessage(TAG + ChatColor.YELLOW + "矿场积分只在虚空矿场世界（" + voidWorld.worldName
                        + "）有效；外部世界的积分在本世界同样无效，请进入矿场世界后查询");
                return true;
            }
            p.sendMessage(TAG + ChatColor.GREEN + "当前矿场积分: " + shop.balance(p)
                    + ChatColor.GRAY + "（仅本世界有效，外部积分在本世界无效，不与其他世界/插件共享）");
            return true;
        }
        if (sub.equals("bot") || sub.equals("botshop")) {
            if (!(s instanceof Player)) { s.sendMessage("仅玩家可购买机器人"); return true; }
            Mine m = mineOf(s, a.length >= 2 ? a[1] : null);
            if (m == null) return true;
            bots.openShop((Player) s, m);
            return true;
        }
        if (sub.equals("bots")) {
            if (!(s instanceof Player)) { s.sendMessage("仅玩家可查询机器人"); return true; }
            bots.listMine((Player) s);
            return true;
        }
        if (sub.equals("exit")) {
            if (!(s instanceof Player)) { s.sendMessage("仅玩家可离开"); return true; }
            Player p = (Player) s;
            if (!voidWorld.enabled || !voidWorld.worldName.equals(p.getWorld().getName())) {
                p.sendMessage(TAG + ChatColor.YELLOW + "你当前不在虚空矿场世界");
                return true;
            }
            voidWorld.unlock(p);
            voidWorld.exit(p);
            return true;
        }
        if (sub.equals("void")) {
            if (!isAdmin(s)) { s.sendMessage(TAG + ChatColor.RED + "需要 OP 权限"); return true; }
            if (!voidWorld.enabled) { s.sendMessage(TAG + ChatColor.YELLOW + "虚空世界已在 config.yml 关闭"); return true; }
            voidWorld.setup(true);
            for (Mine m : mines.values()) queueReset(m, false, "重建虚空世界");
            s.sendMessage(TAG + ChatColor.GREEN + "已重建虚空世界 " + voidWorld.worldName
                    + "（中心返回按钮 + 6 条草路倒计时 + 6 档边界 + 矿场内商店）并重新布矿");
            return true;
        }
        if (sub.equals("purge")) {
            if (!isAdmin(s)) { s.sendMessage(TAG + ChatColor.RED + "需要 OP 权限"); return true; }
            if (!voidWorld.enabled) { s.sendMessage(TAG + ChatColor.YELLOW + "虚空世界已在 config.yml 关闭"); return true; }
            int n = voidWorld.purgeBelowSurface();
            s.sendMessage(TAG + ChatColor.GREEN + "草地层以下已物理清空 " + n + " 格方块"
                    + ChatColor.GRAY + "（仅保留中心池塘结构，非 OP 禁止在下方放方块）");
            return true;
        }
        if (sub.equals("guide")) {
            if (!(s instanceof Player)) { s.sendMessage("仅玩家可打开说明"); return true; }
            shop.openGuide((Player) s);
            return true;
        }
        if (sub.equals("admin")) {
            if (!(s instanceof Player)) { s.sendMessage("仅玩家可打开管理菜单"); return true; }
            Mine m = mineOf(s, a.length >= 2 ? a[1] : null);
            if (m == null) return true;
            openAdmin((Player) s, m);
            return true;
        }
        if (sub.equals("ores")) {
            if (!(s instanceof Player)) { s.sendMessage("仅玩家可打开矿物菜单"); return true; }
            Mine m = mineOf(s, a.length >= 2 ? a[1] : null);
            if (m == null) return true;
            openOres((Player) s, m);
            return true;
        }
        if (sub.equals("reset")) {
            String target = a.length >= 2 ? a[1] : "all";
            Mine.Mode mode = a.length >= 3 ? Mine.Mode.parse(a[2]) : null;
            Material ore = a.length >= 4 ? Mine.parseMaterial(a[3], null) : null;
            for (Mine m : targets(s, target)) {
                if (mode != null) m.mode = mode;
                if (ore != null) {
                    if (mode == Mine.Mode.FIXED || (mode == null && m.mode == Mine.Mode.FIXED)) m.fixedOre = ore;
                    if (mode == Mine.Mode.ROTATE || (mode == null && m.mode == Mine.Mode.ROTATE)) m.currentOre = ore;
                }
                if (m.mode == Mine.Mode.ROTATE && m.currentOre == null) m.nextRotateOre();
                queueReset(m, true, "OP 手动重置");
            }
            s.sendMessage(TAG + ChatColor.GREEN + "已开始重置: " + target + "  (后台分批进行，不卡服)");
            persistConfig();
            return true;
        }
        if (sub.equals("mode")) {
            Mine m = mineOf(s, a.length >= 2 ? a[1] : null);
            if (m == null) return true;
            if (a.length < 3) { s.sendMessage(TAG + ChatColor.RED + "用法: /rmine mode <1-6> <random|fixed|rotate> [矿物]"); return true; }
            Mine.Mode mode = Mine.Mode.parse(a[2]);
            m.mode = mode;
            if (a.length >= 4) {
                if (mode == Mine.Mode.ROTATE && a[3].matches("\\d+")) {
                    int sec = parseInt(s, a, 3, 180, 10, 86400);
                    if (sec < 0) return true;
                    m.rotateSeconds = sec;
                } else {
                    Material ore = Mine.parseMaterial(a[3], null);
                    if (ore == null) { s.sendMessage(TAG + ChatColor.RED + "未知矿物: " + a[3]); return true; }
                    if (mode == Mine.Mode.FIXED) m.fixedOre = ore;
                    if (mode == Mine.Mode.ROTATE) m.currentOre = ore;
                }
            }
            if (mode == Mine.Mode.ROTATE) {
                if (m.currentOre == null) m.nextRotateOre();
                else m.nextRotate = System.currentTimeMillis() + m.rotateSeconds * 1000L;
            }
            queueReset(m, true, "切换模式 " + mode.cn());
            s.sendMessage(TAG + ChatColor.GREEN + "[" + m.id + "档] 模式已设为 " + mode.cn() + "，正在重新布矿");
            persistConfig();
            return true;
        }
        if (sub.equals("ore")) {
            Mine m = mineOf(s, a.length >= 2 ? a[1] : null);
            if (m == null) return true;
            if (a.length < 3) { s.sendMessage(TAG + ChatColor.RED + "用法: /rmine ore <1-6> <矿物名|all|default>"); return true; }
            String arg = a[2];
            if (arg.equalsIgnoreCase("all") || arg.equalsIgnoreCase("全部")) {
                m.allOres();
                m.mode = Mine.Mode.RANDOM;
                queueReset(m, true, "全部矿物随机");
                s.sendMessage(TAG + ChatColor.GREEN + "[" + m.id + "档] 随机池已设为全部 "
                        + Mine.ALL_ORES.size() + " 种矿物，正在重新布矿");
                persistConfig();
                return true;
            }
            if (arg.equalsIgnoreCase("default") || arg.equalsIgnoreCase("默认")) {
                m.defaultPool();
                m.mode = Mine.Mode.RANDOM;
                queueReset(m, true, "恢复默认矿物池");
                s.sendMessage(TAG + ChatColor.GREEN + "[" + m.id + "档] 已恢复本档默认矿物池（"
                        + m.pool.size() + " 种），正在重新布矿");
                persistConfig();
                return true;
            }
            Material ore = Mine.parseMaterial(arg, null);
            if (ore == null) { s.sendMessage(TAG + ChatColor.RED + "未知矿物: " + arg); return true; }
            m.mode = Mine.Mode.FIXED;
            m.fixedOre = ore;
            queueReset(m, true, "指定矿物 " + Mine.cnName(ore));
            s.sendMessage(TAG + ChatColor.GREEN + "[" + m.id + "档] 已指定只刷 " + Mine.cnName(ore) + "，正在重新布矿");
            persistConfig();
            return true;
        }
        if (sub.equals("pool")) {
            Mine m = mineOf(s, a.length >= 2 ? a[1] : null);
            if (m == null) return true;
            if (a.length < 3) {
                s.sendMessage(TAG + ChatColor.YELLOW + "[" + m.id + "档] 随机池 (" + m.pool.size()
                        + " 种): " + poolText(m));
                s.sendMessage(ChatColor.GRAY + "用法: /rmine pool <1-6> <矿物> [权重，<=0 移出]");
                return true;
            }
            Material ore = Mine.parseMaterial(a[2], null);
            if (ore == null || !Mine.ALL_ORES.contains(ore)) {
                s.sendMessage(TAG + ChatColor.RED + "未知矿物: " + a[2]); return true;
            }
            int weight = a.length >= 4 ? parseInt(s, a, 3, Mine.defaultWeight(ore), 0, 1000) : Mine.defaultWeight(ore);
            if (weight < 0) return true;
            boolean in = m.setPoolOre(ore, weight);
            m.mode = Mine.Mode.RANDOM;
            queueReset(m, true, "矿物池 " + Mine.cnName(ore));
            s.sendMessage(TAG + ChatColor.GREEN + "[" + m.id + "档] " + Mine.cnName(ore)
                    + (in ? (weight > 0 ? " 已加入随机池，权重 " + weight : " 已移出随机池")
                          : " 是最后一种矿物，不能移出")
                    + "；当前池 " + m.pool.size() + " 种，正在重新布矿");
            persistConfig();
            return true;
        }
        if (sub.equals("rotate")) {
            Mine m = mineOf(s, a.length >= 2 ? a[1] : null);
            if (m == null) return true;
            int sec = parseInt(s, a, 2, 180, 10, 86400);
            if (sec < 0) return true;
            m.rotateSeconds = sec;
            m.mode = Mine.Mode.ROTATE;
            m.nextRotate = System.currentTimeMillis() + sec * 1000L;
            queueReset(m, true, "轮换周期 " + sec + "s");
            s.sendMessage(TAG + ChatColor.GREEN + "[" + m.id + "档] 每 " + sec + " 秒刷新一种矿物，正在布矿");
            persistConfig();
            return true;
        }
        if (sub.equals("timer")) {
            String target = a.length >= 2 ? a[1] : "all";
            int sec = parseInt(s, a, 2, 600, 0, 86400);
            if (sec < 0) return true;
            for (Mine m : targets(s, target)) {
                m.autoResetSeconds = sec;
                m.lastReset = System.currentTimeMillis();
                reminded.keySet().removeIf(k -> k.startsWith(m.id + ":"));
            }
            s.sendMessage(TAG + ChatColor.GREEN + "已设置 " + target + " 自动重置周期: "
                    + (sec == 0 ? "关闭" : sec + " 秒"));
            persistConfig();
            return true;
        }
        if (sub.equals("density")) {
            Mine m = mineOf(s, a.length >= 2 ? a[1] : null);
            if (m == null) return true;
            int pct = parseInt(s, a, 2, 15, 1, 80);
            if (pct < 0) return true;
            m.density = pct / 100.0;
            queueReset(m, true, "密度 " + pct + "%");
            s.sendMessage(TAG + ChatColor.GREEN + "[" + m.id + "档] 密度已设为 " + pct + "%");
            persistConfig();
            return true;
        }
        if (sub.equals("select")) {
            if (!(s instanceof Player)) { s.sendMessage("仅玩家可框选区域"); return true; }
            String arg = a.length >= 2 ? a[1] : null;
            if (arg != null && (arg.equalsIgnoreCase("off") || arg.equalsIgnoreCase("cancel"))) {
                selections.remove(((Player) s).getUniqueId());
                s.sendMessage(TAG + ChatColor.YELLOW + "已取消框选");
                return true;
            }
            Mine m = mineOf(s, arg);
            if (m == null) return true;
            selections.put(((Player) s).getUniqueId(), new Selection(m.id, false));
            s.sendMessage(TAG + ChatColor.GREEN + "已进入 [" + m.id + "档] 框选模式");
            s.sendMessage(ChatColor.YELLOW + "点第 1 个角 → 点对角（轻点/长按均可），即完成区域设定并重新布矿");
            s.sendMessage(ChatColor.GRAY + "5 分钟内有效，/rmine cancel 取消");
            return true;
        }
        if (sub.equals("point") || sub.equals("at")) {
            Mine m = mineOf(s, a.length >= 2 ? a[1] : null);
            if (m == null) return true;
            if (a.length >= 5) {
                try {
                    int x = Integer.parseInt(a[2]), y = Integer.parseInt(a[3]), z = Integer.parseInt(a[4]);
                    applyDefaultSize(m, m.world, x, y, z, s);
                } catch (NumberFormatException ex) {
                    s.sendMessage(TAG + ChatColor.RED + "坐标必须是整数: /rmine point <1-6> <x> <y> <z>");
                }
                return true;
            }
            if (!(s instanceof Player)) {
                s.sendMessage(TAG + ChatColor.RED + "控制台请用 /rmine point <1-6> <x> <y> <z>");
                return true;
            }
            selections.put(((Player) s).getUniqueId(), new Selection(m.id, true));
            s.sendMessage(TAG + ChatColor.GREEN + "已进入 [" + m.id + "档] 点一格生成模式");
            s.sendMessage(ChatColor.YELLOW + "点击任意一格方块，即以该格为中心按 "
                    + m.sizeText() + " 生成 [" + m.id + "档] 矿场");
            s.sendMessage(ChatColor.GRAY + "/rmine cancel 取消");
            return true;
        }
        if (sub.equals("cancel")) {
            if (s instanceof Player) selections.remove(((Player) s).getUniqueId());
            s.sendMessage(TAG + ChatColor.YELLOW + "已取消框选");
            return true;
        }
        if (sub.equals("area")) {
            Mine m = mineOf(s, a.length >= 2 ? a[1] : null);
            if (m == null) return true;
            if (a.length < 8) {
                s.sendMessage(TAG + ChatColor.RED + "用法: /rmine area <1-6> <x1> <y1> <z1> <x2> <y2> <z2>");
                return true;
            }
            try {
                int x1 = Integer.parseInt(a[2]), y1 = Integer.parseInt(a[3]), z1 = Integer.parseInt(a[4]);
                int x2 = Integer.parseInt(a[5]), y2 = Integer.parseInt(a[6]), z2 = Integer.parseInt(a[7]);
                applyArea(m, m.world, x1, y1, z1, x2, y2, z2, s);
            } catch (NumberFormatException ex) {
                s.sendMessage(TAG + ChatColor.RED + "坐标必须是整数");
            }
            return true;
        }
        if (sub.equals("region")) {
            if (!(s instanceof Player)) { s.sendMessage("仅玩家可设置区域"); return true; }
            Mine m = mineOf(s, a.length >= 2 ? a[1] : null);
            if (m == null) return true;
            Location l = ((Player) s).getLocation();
            int defW = m.maxX - m.minX + 1;
            int defH = m.maxY - m.minY + 1;
            int defD = m.maxZ - m.minZ + 1;
            int w = parseInt(s, a, 2, defW, 4, 64);
            int h = parseInt(s, a, 3, defH, 3, 32);
            int d = parseInt(s, a, 4, defD, 4, 64);
            if (w < 0 || h < 0 || d < 0) return true;
            int cx = l.getBlockX(), cy = l.getBlockY() - h / 2, cz = l.getBlockZ();
            applyArea(m, l.getWorld().getName(), cx - w / 2, cy, cz - d / 2,
                    cx - w / 2 + w - 1, cy + h - 1, cz - d / 2 + d - 1, s);
            return true;
        }
        if (sub.equals("setworld")) {
            String wname = a.length >= 2 ? a[1] : (s instanceof Player ? ((Player) s).getWorld().getName() : null);
            if (wname == null || Bukkit.getWorld(wname) == null) {
                s.sendMessage(TAG + ChatColor.RED + "世界不存在或未加载: " + wname);
                return true;
            }
            for (Mine m : mines.values()) m.world = wname;
            s.sendMessage(TAG + ChatColor.GREEN + "全部 6 档矿场已切换到世界 " + wname + "，输入 /rmine reset all 重新布矿");
            persistConfig();
            return true;
        }
        if (sub.equals("toggle")) {
            Mine m = mineOf(s, a.length >= 2 ? a[1] : null);
            if (m == null) return true;
            m.enabled = !m.enabled;
            s.sendMessage(TAG + ChatColor.GREEN + "[" + m.id + "档] " + (m.enabled ? "已启用" : "已停用"));
            persistConfig();
            return true;
        }
        if (sub.equals("auto")) {
            autoResetEnabled = !autoResetEnabled;
            s.sendMessage(TAG + ChatColor.GREEN + "全局定时重置已" + (autoResetEnabled ? "开启" : "关闭"));
            persistConfig();
            return true;
        }
        if (sub.equals("reload")) {
            loadConfig();
            s.sendMessage(TAG + ChatColor.GREEN + "配置已重载");
            return true;
        }
        sendHelp(s);
        return true;
    }

    /** 以指定一格为中心，按该档默认尺寸生成矿场 */
    private void applyDefaultSize(Mine m, String world, int x, int y, int z, CommandSender s) {
        Mine def = Mine.defaults(m.id);
        int w = def.maxX - def.minX + 1;
        int h = def.maxY - def.minY + 1;
        int d = def.maxZ - def.minZ + 1;
        int x0 = x - w / 2, y0 = y - h / 2, z0 = z - d / 2;
        applyArea(m, world, x0, y0, z0, x0 + w - 1, y0 + h - 1, z0 + d - 1, s);
    }

    /** OP 指定区域统一入口：自动排序两角、校验尺寸、重新布矿并保存 */
    private void applyArea(Mine m, String world, int x1, int y1, int z1, int x2, int y2, int z2, CommandSender s) {
        int w = Math.abs(x2 - x1) + 1;
        int h = Math.abs(y2 - y1) + 1;
        int d = Math.abs(z2 - z1) + 1;
        if (w < 3 || d < 3 || h < 3 || w > 64 || d > 64 || h > 32) {
            s.sendMessage(TAG + ChatColor.RED + "区域尺寸需在 宽3~64 × 高3~32 × 深3~64 之间，当前 "
                    + w + "×" + h + "×" + d);
            return;
        }
        m.world = world;
        m.minX = Math.min(x1, x2); m.maxX = Math.max(x1, x2);
        m.minY = Math.min(y1, y2); m.maxY = Math.max(y1, y2);
        m.minZ = Math.min(z1, z2); m.maxZ = Math.max(z1, z2);
        queueReset(m, true, "OP 指定区域");
        s.sendMessage(TAG + ChatColor.GREEN + "[" + m.id + "档] 区域已设为 " + m.world
                + " " + m.minX + "," + m.minY + "," + m.minZ + " ~ "
                + m.maxX + "," + m.maxY + "," + m.maxZ + " 尺寸 " + m.sizeText());
        s.sendMessage(ChatColor.GRAY + "  已在自然地形中布矿；已有建筑/基岩/照明会保留，建议选地下空旷处");
        persistConfig();
    }

    private void sendHelp(CommandSender s) {
        s.sendMessage(TAG + ChatColor.BOLD + "===== 随机矿场 · 6档尺寸 =====");
        s.sendMessage(ChatColor.AQUA + "/rmine" + ChatColor.GRAY + " 打开矿场总览菜单（手机端推荐）");
        s.sendMessage(ChatColor.AQUA + "/rmine guide" + ChatColor.GRAY + " 打开「怎么获得」玩法说明（矿场/矿物/积分/物品/管理杖）");
        s.sendMessage(ChatColor.AQUA + "/rmine tp <1-6>" + ChatColor.GRAY + " 传送到指定档；/rmine back 返回");
        s.sendMessage(ChatColor.AQUA + "/rmine exit" + ChatColor.GRAY + " 离开虚空矿场（身上物品清空，仅商店兑换物保留）");
        s.sendMessage(ChatColor.AQUA + "/rmine info [1-6]" + ChatColor.GRAY + " 查看尺寸/模式/倒计时");
        s.sendMessage(ChatColor.AQUA + "/rmine check <1-6>" + ChatColor.GRAY + " 统计实际刷出的矿物数量");
        s.sendMessage(ChatColor.AQUA + "/rmine bot [1-6]" + ChatColor.GRAY + " 打开矿场机器人商店（1-8级，可升级）");
        s.sendMessage(ChatColor.AQUA + "/rmine bots" + ChatColor.GRAY + " 查看自己放下的机器人与待领取积分");
        s.sendMessage(ChatColor.YELLOW + "--- OP 管理 ---");
        s.sendMessage(ChatColor.YELLOW + "/rmine wand" + ChatColor.GRAY + " 领取 OP 管理杖（点方块选档定区域 / 点矿场管理，手机全程点选）");
        s.sendMessage(ChatColor.YELLOW + "/rmine admin <1-6>" + ChatColor.GRAY + " 打开图形管理面板");
        s.sendMessage(ChatColor.YELLOW + "/rmine reset <1-6|all> [random|fixed|rotate] [矿物]" + ChatColor.GRAY + " 立即重置");
        s.sendMessage(ChatColor.YELLOW + "/rmine mode <1-6> <random|fixed|rotate> [矿物|秒]" + ChatColor.GRAY + " 切换出矿模式");
        s.sendMessage(ChatColor.YELLOW + "/rmine ore <1-6> <矿物|all|default>" + ChatColor.GRAY + " 指定单一 / 全部29种随机 / 恢复本档默认");
        s.sendMessage(ChatColor.YELLOW + "/rmine pool <1-6> <矿物> [权重]" + ChatColor.GRAY + " 增删本档随机池矿物（权重<=0移出）");
        s.sendMessage(ChatColor.YELLOW + "/rmine rotate <1-6> <秒>" + ChatColor.GRAY + " 每隔几秒刷新一种矿物");
        s.sendMessage(ChatColor.YELLOW + "/rmine timer <1-6|all> <秒|0>" + ChatColor.GRAY + " 自动重置周期，0关闭");
        s.sendMessage(ChatColor.YELLOW + "/rmine density <1-6> <百分比>" + ChatColor.GRAY + " 矿物密度");
        s.sendMessage(ChatColor.YELLOW + "/rmine point <1-6> [x y z]" + ChatColor.GRAY + " 指定一格按该档尺寸生成矿场（不填坐标为点击选格）");
        s.sendMessage(ChatColor.YELLOW + "/rmine select <1-6>" + ChatColor.GRAY + " 框选：点第1角、点对角定区域（轻点/长按均可）");
        s.sendMessage(ChatColor.YELLOW + "/rmine area <1-6> <x1> <y1> <z1> <x2> <y2> <z2>" + ChatColor.GRAY + " 用坐标指定区域");
        s.sendMessage(ChatColor.YELLOW + "/rmine region <1-6> [宽] [高] [深]" + ChatColor.GRAY + " 以站立处中心重设区域");
        s.sendMessage(ChatColor.YELLOW + "/rmine setworld [世界]" + ChatColor.GRAY + " 全部矿场切换世界");
        s.sendMessage(ChatColor.YELLOW + "/rmine shop score [矿物 积分] | shop fill set <方块> <每组积分> | shop build set <物品> <数量> <积分> | shop tool set <工具> <数量> <积分> | shop fish [set 渔获 积分] | shop rod | shop upgrade [rod] | shop list" + ChatColor.GRAY + " 商店管理");
        s.sendMessage(ChatColor.YELLOW + "/rmine points" + ChatColor.GRAY + " 查看积分（仅矿场世界有效，外部积分在本世界无效）；东侧小平台浮空积分榜显示 TOP 5 与我的排名");
        s.sendMessage(ChatColor.YELLOW + "/rmine void" + ChatColor.GRAY + " OP 重建虚空世界并重新布局 6 档");
        s.sendMessage(ChatColor.YELLOW + "/rmine purge" + ChatColor.GRAY + " OP 立即物理清空草地层以下所有方块（保留池塘）");
        s.sendMessage(ChatColor.YELLOW + "/rmine auto | toggle <1-6> | reload" + ChatColor.GRAY + " 全局定时开关 / 启停档位 / 重载");
    }

    public boolean isAdmin(CommandSender s) {
        return s.isOp() || s.hasPermission(PERM_ADMIN);
    }

    private Mine mineOf(CommandSender s, String arg) {
        if (arg == null) {
            if (s instanceof Player) {
                Location l = ((Player) s).getLocation();
                for (Mine m : mines.values()) if (m.contains(l)) return m;
            }
            s.sendMessage(TAG + ChatColor.RED + "请指定档位 1-6");
            return null;
        }
        try {
            int id = Integer.parseInt(arg);
            Mine m = mines.get(id);
            if (m == null) s.sendMessage(TAG + ChatColor.RED + "档位只能是 1-6");
            return m;
        } catch (NumberFormatException e) {
            s.sendMessage(TAG + ChatColor.RED + "档位只能是数字 1-6: " + arg);
            return null;
        }
    }

    private List<Mine> targets(CommandSender s, String arg) {
        List<Mine> out = new ArrayList<>();
        if (arg.equalsIgnoreCase("all") || arg.equals("全部")) return new ArrayList<>(mines.values());
        Mine m = mineOf(s, arg);
        if (m != null) out.add(m);
        return out;
    }

    private int parseInt(CommandSender s, String[] a, int idx, int def, int min, int max) {
        if (a.length <= idx) return def;
        try {
            int v = Integer.parseInt(a[idx]);
            if (v < min || v > max) {
                s.sendMessage(TAG + ChatColor.RED + "数值需在 " + min + " ~ " + max + " 之间");
                return -1;
            }
            return v;
        } catch (NumberFormatException e) {
            s.sendMessage(TAG + ChatColor.RED + "不是有效数字: " + a[idx]);
            return -1;
        }
    }

    private String poolText(Mine m) {
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<Material, Integer> e : m.pool.entrySet()) {
            if (sb.length() > 0) sb.append(ChatColor.GRAY + ", ");
            sb.append(ChatColor.AQUA).append(Mine.cnName(e.getKey()))
                    .append(ChatColor.DARK_GRAY).append("(").append(e.getValue()).append(")");
        }
        return sb.toString();
    }

    private String currentText(Mine m) {
        if (m.mode == Mine.Mode.FIXED) return "指定 " + Mine.cnName(m.fixedOre);
        if (m.mode == Mine.Mode.ROTATE) return "轮换中 " + Mine.cnName(m.currentOre);
        return "池内 " + m.pool.size() + " 种矿物加权随机";
    }

    @Override
    public List<String> onTabComplete(CommandSender s, Command cmd, String label, String[] a) {
        List<String> out = new ArrayList<>();
        if (a.length == 1) {
            out.addAll(Arrays.asList("menu", "tp", "back", "info", "check", "help", "reset", "mode",
                    "ore", "pool", "rotate", "timer", "density", "wand", "point", "at", "select", "area", "cancel", "region",
                    "admin", "ores", "shop", "points", "bot", "bots", "guide", "exit", "void", "setworld", "auto", "reload"));
        } else if (a.length == 2) {
            if (a[0].equalsIgnoreCase("reset") || a[0].equalsIgnoreCase("timer")) {
                out.add("all");
            }
            for (int i = 1; i <= MINES; i++) out.add(String.valueOf(i));
        } else if (a.length == 3) {
            if (a[0].equalsIgnoreCase("mode")) out.addAll(Arrays.asList("random", "fixed", "rotate"));
            else if (a[0].equalsIgnoreCase("ore")) {
                out.addAll(Arrays.asList("all", "default"));
                for (Material mat : Mine.ALL_ORES) out.add(mat.name());
            } else if (a[0].equalsIgnoreCase("pool")) {
                for (Material mat : Mine.ALL_ORES) out.add(mat.name());
            }
        }
        if (a.length >= 2 && a[0].equalsIgnoreCase("shop")) {
            out.clear();
            out.addAll(shop.tab(a));
        }
        String pre = a[a.length - 1].toLowerCase(Locale.ROOT);
        out.removeIf(x -> !x.toLowerCase(Locale.ROOT).startsWith(pre));
        return out;
    }

    // ==================== GUI ====================

    public static class GuiHolder implements InventoryHolder {
        public final String page;
        public final int mineId;
        public GuiHolder(String page, int mineId) { this.page = page; this.mineId = mineId; }
        @Override
        public Inventory getInventory() { return null; }
    }

    private ItemStack item(Material m, String title, String... lore) {
        ItemStack it = new ItemStack(m == null ? Material.STONE : m);
        ItemMeta meta = it.getItemMeta();
        if (meta != null) {
            meta.setDisplayName(title);
            List<String> ls = new ArrayList<>();
            for (String l : lore) ls.add(l);
            meta.setLore(ls);
            it.setItemMeta(meta);
        }
        return it;
    }

    private void fillBorder(Inventory inv) {
        ItemStack glass = item(Material.LIGHT_BLUE_STAINED_GLASS_PANE, " ");
        for (int i = 0; i < inv.getSize(); i++) {
            int row = i / 9, col = i % 9;
            if (row == 0 || row == 5 || col == 0 || col == 8) inv.setItem(i, glass);
        }
    }

    private static final Material[] TIER_ICON = {
            Material.COAL_ORE, Material.GOLD_ORE, Material.DIAMOND_ORE,
            Material.NETHER_QUARTZ_ORE, Material.DEEPSLATE_DIAMOND_ORE, Material.EMERALD_BLOCK
    };

    public void openMenu(Player p) {
        Inventory inv = Bukkit.createInventory(new GuiHolder("menu", 0), 54,
                ChatColor.AQUA + "⛏ 随机矿场 · 6档尺寸");
        fillBorder(inv);
        int[] slots = {20, 22, 24, 38, 40, 42};
        long now = System.currentTimeMillis();
        for (int i = 1; i <= MINES; i++) {
            Mine m = mines.get(i);
            long left = m.remainResetMillis(now) / 1000;
            String reset = left < 0 ? "关闭" : (left / 60) + "分" + (left % 60) + "秒";
            List<String> lore = new ArrayList<>(Arrays.asList(
                    ChatColor.GOLD + "尺寸: " + m.sizeText(),
                    ChatColor.YELLOW + "模式: " + m.mode.cn(),
                    ChatColor.AQUA + "出矿: " + currentText(m),
                    ChatColor.GREEN + "密度: " + (int) (m.density * 100) + "%",
                    ChatColor.GRAY + "自动重置: " + (m.autoResetSeconds <= 0 ? "关闭" : reset + "后"),
                    ChatColor.GRAY + "矿物池: " + m.pool.size() + " 种",
                    m.enabled ? "" : ChatColor.RED + "[已停用]",
                    ChatColor.WHITE + "左键: 传送进矿场",
                    ChatColor.DARK_GRAY + "OP 右键: 管理此档"
            ));
            inv.setItem(slots[i - 1], item(TIER_ICON[i - 1],
                    ChatColor.AQUA + "[" + i + "档] " + m.name, lore.toArray(new String[0])));
        }
        inv.setItem(49, item(Material.BOOK, ChatColor.YELLOW + "怎么获得 · 玩法说明",
                ChatColor.GRAY + "矿场 / 矿物 / 积分 / 物品 / 管理杖获取方式",
                ChatColor.GOLD + "矿场内部入口左侧讲台卖矿，右侧木桶换物品",
                ChatColor.GRAY + "/rmine guide 打开本页 · /rmine help 全部命令"));
        p.openInventory(inv);
    }

    /** 管理杖选档菜单：选档后点一格生成或框选区域，手机全程点选 */
    public void openWand(Player p) {
        Inventory inv = Bukkit.createInventory(new GuiHolder("wand", 0), 54,
                ChatColor.GOLD + "✦ 管理杖 · 选档定区域");
        fillBorder(inv);
        int[] slots = {20, 22, 24, 38, 40, 42};
        for (int i = 1; i <= MINES; i++) {
            Mine m = mines.get(i);
            inv.setItem(slots[i - 1], item(TIER_ICON[i - 1],
                    ChatColor.GOLD + "[" + i + "档] " + m.name,
                    ChatColor.GOLD + "尺寸: " + m.sizeText(),
                    ChatColor.GRAY + "当前: " + m.world + " " + m.minX + "," + m.minY + "," + m.minZ,
                    ChatColor.AQUA + "轻点/左键: 点一格按此档尺寸生成",
                    ChatColor.YELLOW + "长按/右键: 两点框选自定义区域"));
        }
        inv.setItem(49, item(adminTool, ChatColor.GOLD + "手机操作说明",
                ChatColor.WHITE + "1. 点上面 1-6 档选规格",
                ChatColor.WHITE + "2. 轻点 → 点一格即按该档尺寸生成",
                ChatColor.WHITE + "3. 长按 → 点第1角、点对角框选",
                ChatColor.GRAY + "/rmine cancel 取消选择"));
        p.openInventory(inv);
    }

    public void openAdmin(Player p, Mine m) {
        Inventory inv = Bukkit.createInventory(new GuiHolder("admin", m.id), 54,
                ChatColor.AQUA + "[" + m.id + "档] 矿场管理");
        fillBorder(inv);
        inv.setItem(10, item(Material.EMERALD, ChatColor.GREEN + "模式: 随机分布",
                ChatColor.GRAY + "矿物池内按权重随机混合",
                m.mode == Mine.Mode.RANDOM ? ChatColor.AQUA + "● 当前模式" : ChatColor.WHITE + "点击切换并重置"));
        inv.setItem(12, item(m.fixedOre, ChatColor.GOLD + "模式: 指定单一矿物",
                ChatColor.GRAY + "整场只刷 " + Mine.cnName(m.fixedOre),
                m.mode == Mine.Mode.FIXED ? ChatColor.AQUA + "● 当前模式" : ChatColor.WHITE + "点击切换并重置"));
        inv.setItem(14, item(Material.CLOCK, ChatColor.LIGHT_PURPLE + "模式: 定时轮换矿物",
                ChatColor.GRAY + "每 " + m.rotateSeconds + " 秒刷新一种矿物",
                m.mode == Mine.Mode.ROTATE ? ChatColor.AQUA + "● 当前模式" : ChatColor.WHITE + "点击切换并重置"));
        inv.setItem(16, item(Material.REDSTONE_BLOCK, ChatColor.RED + "立即重置本档",
                ChatColor.GRAY + "按当前模式与密度重新布矿"));

        inv.setItem(19, item(Material.CLOCK, ChatColor.YELLOW + "自动重置 +5 分钟",
                ChatColor.GRAY + "当前: " + (m.autoResetSeconds <= 0 ? "关闭" : m.autoResetSeconds + " 秒")));
        inv.setItem(21, item(Material.BARRIER, ChatColor.RED + "关闭自动重置",
                ChatColor.GRAY + "仅 OP 手动 /rmine reset"));
        inv.setItem(23, item(Material.REPEATER, ChatColor.LIGHT_PURPLE + "轮换周期 +60 秒",
                ChatColor.GRAY + "当前: " + m.rotateSeconds + " 秒"));
        inv.setItem(25, item(Material.DIAMOND, ChatColor.AQUA + "矿物密度 +3%",
                ChatColor.GRAY + "当前: " + (int) (m.density * 100) + "%"));
        inv.setItem(27, item(adminTool, ChatColor.GOLD + "框选矿场区域",
                ChatColor.GRAY + "点击后点第1角、点对角（轻点/长按均可）",
                ChatColor.GRAY + "当前: " + m.world + " " + m.minX + "," + m.minY + "," + m.minZ
                        + " ~ " + m.maxX + "," + m.maxY + "," + m.maxZ));
        inv.setItem(29, item(Material.DIAMOND_PICKAXE, ChatColor.GOLD + "点一格生成矿场",
                ChatColor.GRAY + "点击后点任意一格，按 [" + m.id + "档] 尺寸生成",
                ChatColor.GRAY + "或 /rmine point " + m.id + " <x> <y> <z>"));
        inv.setItem(28, item(Material.HOPPER, ChatColor.GOLD + "全部矿物 · 指定或随机池",
                ChatColor.GRAY + "当前随机池 " + m.pool.size() + " 种",
                ChatColor.WHITE + "轻点 → 加入/移出随机池",
                ChatColor.YELLOW + "长按 → 指定本档只刷一种",
                ChatColor.GRAY + "另可一键全部 " + Mine.ALL_ORES.size() + " 种 / 恢复默认"));
        inv.setItem(30, item(Material.ENDER_PEARL, ChatColor.AQUA + "传送进矿场",
                ChatColor.GRAY + m.sizeText()));
        inv.setItem(32, item(m.enabled ? Material.GREEN_WOOL : Material.RED_WOOL,
                ChatColor.WHITE + (m.enabled ? "档位: 已启用" : "档位: 已停用"),
                ChatColor.GRAY + "点击切换启停"));
        inv.setItem(34, item(Material.PAPER, ChatColor.YELLOW + "当前配置",
                ChatColor.GOLD + "尺寸: " + m.sizeText(),
                ChatColor.AQUA + "区域: " + m.world + " " + m.minX + "," + m.minY + "," + m.minZ
                        + " ~ " + m.maxX + "," + m.maxY + "," + m.maxZ,
                ChatColor.GRAY + "基底: " + Mine.cnName(m.base),
                ChatColor.GRAY + "矿物池: " + m.pool.size() + " 种"));

        // 本档矿物池快捷指定
        int[] oreSlots = {37, 38, 39, 40, 41, 42, 43, 46, 47, 48};
        int k = 0;
        for (Material mat : m.pool.keySet()) {
            if (k >= oreSlots.length) break;
            inv.setItem(oreSlots[k++], item(mat, ChatColor.AQUA + "刷: " + Mine.cnName(mat),
                    ChatColor.GRAY + "点击 → 指定此矿物并重置"));
        }
        inv.setItem(49, item(Material.ARROW, ChatColor.WHITE + "返回总览"));
        p.openInventory(inv);
    }

    /** 全矿物选择：轻点=加入/移出本档随机池，长按=指定只刷此矿物，另有一键全部/恢复默认 */
    public void openOres(Player p, Mine m) {
        Inventory inv = Bukkit.createInventory(new GuiHolder("ores", m.id), 54,
                ChatColor.AQUA + "[" + m.id + "档] 全部矿物 · 指定或随机池");
        fillBorder(inv);
        inv.setItem(1, item(Material.DIAMOND_BLOCK, ChatColor.GOLD + "全部矿物 (" + Mine.ALL_ORES.size() + "种混合)",
                ChatColor.GRAY + "一键加入全部矿物到本档随机池",
                ChatColor.GRAY + "稀有度分层权重，切到随机分布并重新布矿"));
        inv.setItem(4, item(Material.HOPPER, ChatColor.YELLOW + "恢复本档默认矿物池",
                ChatColor.GRAY + "当前池 " + m.pool.size() + " 种（/rmine pool " + m.id + " 查看明细）",
                ChatColor.GRAY + "点击恢复初始配置并重新布矿"));
        inv.setItem(7, item(Material.ARROW, ChatColor.WHITE + "返回管理页"));
        inv.setItem(49, item(Material.ARROW, ChatColor.WHITE + "返回管理页"));

        int[] oreSlots = {10,11,12,13,14,15,16, 19,20,21,22,23,24,25,
                28,29,30,31,32,33,34, 37,38,39,40,41,42,43,
                46,47,48,50,51,52};
        int i = 0;
        for (Material mat : Mine.ALL_ORES) {
            if (i >= oreSlots.length) break;
            boolean inPool = m.pool.containsKey(mat);
            List<String> lore = new ArrayList<>();
            lore.add(ChatColor.GRAY + mat.name());
            lore.add(inPool ? ChatColor.GREEN + "● 在随机池 (权重 " + m.pool.get(mat) + ")"
                            : ChatColor.RED + "○ 不在随机池");
            if (m.fixedOre == mat) lore.add(ChatColor.GOLD + "● 当前指定矿物");
            lore.add(ChatColor.WHITE + "轻点 → 加入/移出随机池");
            lore.add(ChatColor.YELLOW + "长按 → 指定本档只刷此矿物");
            inv.setItem(oreSlots[i++], item(mat, ChatColor.AQUA + Mine.cnName(mat), lore.toArray(new String[0])));
        }
        p.openInventory(inv);
    }

    @EventHandler
    public void onClick(InventoryClickEvent e) {
        if (!(e.getWhoClicked() instanceof Player)) return;
        if (!(e.getView().getTopInventory().getHolder() instanceof GuiHolder)) return;
        e.setCancelled(true);
        Player p = (Player) e.getWhoClicked();
        GuiHolder h = (GuiHolder) e.getView().getTopInventory().getHolder();
        int slot = e.getRawSlot();
        if (slot >= 54 || e.getCurrentItem() == null) return;

        if (h.page.equals("wand")) {
            int id = slotToTier(slot);
            if (id <= 0) return;
            Mine m = mines.get(id);
            boolean twoPoints = e.isRightClick();
            selections.put(p.getUniqueId(), new Selection(id, !twoPoints));
            p.closeInventory();
            if (twoPoints) {
                p.sendMessage(TAG + ChatColor.GREEN + "[" + id + "档] 自定义框选：点第 1 角 → 点对角完成");
            } else {
                p.sendMessage(TAG + ChatColor.GREEN + "[" + id + "档] 点一格生成：点任意一格按 "
                        + m.sizeText() + " 生成矿场");
            }
            p.sendMessage(ChatColor.GRAY + "/rmine cancel 取消");
            return;
        }
        if (h.page.equals("menu")) {
            if (slot == 49) { shop.openGuide(p); return; }
            int id = slotToTier(slot);
            if (id <= 0) return;
            Mine m = mines.get(id);
            if (e.isRightClick()) {
                if (isAdmin(p)) openAdmin(p, m);
                else p.sendMessage(TAG + ChatColor.RED + "需要 OP 权限管理矿场");
            } else teleport(p, m);
            return;
        }
        Mine m = mines.get(h.mineId);
        if (m == null) return;
        if (!isAdmin(p)) { p.sendMessage(TAG + ChatColor.RED + "需要 OP 权限"); return; }

        if (h.page.equals("ores")) {
            if (slot == 49 || slot == 7) { openAdmin(p, m); return; }
            if (slot == 1) {
                m.allOres();
                m.mode = Mine.Mode.RANDOM;
                queueReset(m, true, "全部矿物随机");
                p.sendMessage(TAG + ChatColor.GREEN + "[" + m.id + "档] 已设为全部 "
                        + Mine.ALL_ORES.size() + " 种矿物随机分布，正在重新布矿");
                persistConfig();
                openOres(p, m);
                return;
            }
            if (slot == 4) {
                m.defaultPool();
                m.mode = Mine.Mode.RANDOM;
                queueReset(m, true, "恢复默认矿物池");
                p.sendMessage(TAG + ChatColor.GREEN + "[" + m.id + "档] 已恢复默认矿物池（"
                        + m.pool.size() + " 种），正在重新布矿");
                persistConfig();
                openOres(p, m);
                return;
            }
            Material mat = e.getCurrentItem().getType();
            if (!Mine.ALL_ORES.contains(mat)) return;
            if (e.isRightClick()) { setFixed(p, m, mat); return; } // 长按/右键 = 指定单一矿物
            boolean in = m.togglePool(mat);
            m.mode = Mine.Mode.RANDOM;
            queueReset(m, true, "矿物池 " + Mine.cnName(mat));
            p.sendMessage(TAG + ChatColor.GREEN + "[" + m.id + "档] " + Mine.cnName(mat)
                    + (in ? " 已加入随机池" : " 已移出随机池")
                    + "；当前池 " + m.pool.size() + " 种，正在重新布矿");
            persistConfig();
            openOres(p, m);
            return;
        }
        // admin 页
        switch (slot) {
            case 10: setMode(p, m, Mine.Mode.RANDOM, null); break;
            case 12: setMode(p, m, Mine.Mode.FIXED, m.fixedOre); break;
            case 14: setMode(p, m, Mine.Mode.ROTATE, null); break;
            case 16: queueReset(m, true, "OP 菜单重置");
                     p.sendMessage(TAG + ChatColor.GREEN + "已开始重置 [" + m.id + "档]"); break;
            case 19: m.autoResetSeconds += 300; m.lastReset = System.currentTimeMillis();
                     p.sendMessage(TAG + ChatColor.GREEN + "自动重置: " + m.autoResetSeconds + " 秒");
                     persistConfig(); openAdmin(p, m); break;
            case 21: m.autoResetSeconds = 0;
                     p.sendMessage(TAG + ChatColor.GREEN + "自动重置已关闭");
                     persistConfig(); openAdmin(p, m); break;
            case 23: m.rotateSeconds += 60; m.nextRotate = System.currentTimeMillis() + m.rotateSeconds * 1000L;
                     p.sendMessage(TAG + ChatColor.GREEN + "轮换周期: " + m.rotateSeconds + " 秒");
                     persistConfig(); openAdmin(p, m); break;
            case 25: m.density = Math.min(0.8, m.density + 0.03);
                     queueReset(m, true, "密度 " + (int) (m.density * 100) + "%");
                     p.sendMessage(TAG + ChatColor.GREEN + "密度: " + (int) (m.density * 100) + "%");
                     persistConfig(); break;
            case 29:
                selections.put(p.getUniqueId(), new Selection(m.id, true));
                p.closeInventory();
                p.sendMessage(TAG + ChatColor.GREEN + "已进入 [" + m.id + "档] 点一格生成模式");
                p.sendMessage(ChatColor.YELLOW + "点击任意一格方块，即以该格为中心按 "
                        + m.sizeText() + " 生成 [" + m.id + "档] 矿场");
                p.sendMessage(ChatColor.GRAY + "/rmine cancel 取消");
                break;
            case 27:
                selections.put(p.getUniqueId(), new Selection(m.id, false));
                p.closeInventory();
                p.sendMessage(TAG + ChatColor.GREEN + "已进入 [" + m.id + "档] 框选模式");
                p.sendMessage(ChatColor.YELLOW + "点第 1 个角 → 点对角（轻点/长按均可），即完成区域设定并重新布矿");
                p.sendMessage(ChatColor.GRAY + "/rmine cancel 取消");
                break;
            case 28: openOres(p, m); break;
            case 30: teleport(p, m); break;
            case 32: m.enabled = !m.enabled;
                     p.sendMessage(TAG + ChatColor.GREEN + "[" + m.id + "档] " + (m.enabled ? "已启用" : "已停用"));
                     persistConfig(); openAdmin(p, m); break;
            case 49: openMenu(p); break;
            default:
                Material mat = e.getCurrentItem().getType();
                if (Mine.ALL_ORES.contains(mat)) setFixed(p, m, mat);
                break;
        }
    }

    private int slotToTier(int slot) {
        int[] slots = {20, 22, 24, 38, 40, 42};
        for (int i = 0; i < slots.length; i++) if (slots[i] == slot) return i + 1;
        return 0;
    }

    private void teleport(Player p, Mine m) {
        World w = Bukkit.getWorld(m.world);
        if (w == null) { p.sendMessage(TAG + ChatColor.RED + "世界 " + m.world + " 未加载"); return; }
        Mine.BACK.put(p.getUniqueId(), p.getLocation());
        voidWorld.remember(p, m.spawn(w));
        voidWorld.unlock(p);
        p.teleport(m.spawn(w));
        p.sendMessage(TAG + ChatColor.GREEN + "已传送至 " + m.name + " (" + m.sizeText() + ")");
        p.sendMessage(ChatColor.GRAY + "  " + currentText(m) + " | /rmine back 返回");
        p.closeInventory();
    }

    private void setMode(Player p, Mine m, Mine.Mode mode, Material ore) {
        m.mode = mode;
        if (ore != null) m.fixedOre = ore;
        if (mode == Mine.Mode.ROTATE) {
            if (m.currentOre == null) m.nextRotateOre();
            else m.nextRotate = System.currentTimeMillis() + m.rotateSeconds * 1000L;
        }
        queueReset(m, true, "模式 → " + mode.cn());
        p.sendMessage(TAG + ChatColor.GREEN + "[" + m.id + "档] 模式: " + mode.cn() + "，正在重新布矿");
        persistConfig();
        openAdmin(p, m);
    }

    private void setFixed(Player p, Mine m, Material mat) {
        m.mode = Mine.Mode.FIXED;
        m.fixedOre = mat;
        queueReset(m, true, "指定 " + Mine.cnName(mat));
        p.sendMessage(TAG + ChatColor.GREEN + "[" + m.id + "档] 已指定只刷 " + Mine.cnName(mat) + "，正在重新布矿");
        persistConfig();
        openAdmin(p, m);
    }

    /** OP 选点：手机轻点/长按均可，点第 1 角再点对角即完成 */
    @EventHandler
    public void onSelect(PlayerInteractEvent e) {
        Player p = e.getPlayer();
        Selection sel = selections.get(p.getUniqueId());
        if (sel == null) return;
        if (System.currentTimeMillis() > sel.expire) {
            selections.remove(p.getUniqueId());
            p.sendMessage(TAG + ChatColor.YELLOW + "选点已超时，请重新手持管理杖点方块");
            return;
        }
        Action act = e.getAction();
        if (act != Action.LEFT_CLICK_BLOCK && act != Action.RIGHT_CLICK_BLOCK) return;
        e.setCancelled(true);
        Block b = e.getClickedBlock();
        if (b == null) return;
        Mine m = mines.get(sel.mineId);
        if (m == null) { selections.remove(p.getUniqueId()); return; }
        if (sel.pickOne) {
            selections.remove(p.getUniqueId());
            Location f = b.getLocation();
            applyDefaultSize(m, b.getWorld().getName(), f.getBlockX(), f.getBlockY(), f.getBlockZ(), p);
            return;
        }
        if (sel.first == null) {
            sel.first = b.getLocation();
            p.sendMessage(TAG + ChatColor.GREEN + "已定第 1 角: "
                    + b.getX() + "," + b.getY() + "," + b.getZ()
                    + "，再点对角完成 [" + m.id + "档] 区域");
            return;
        }
        if (!sel.first.getWorld().equals(b.getWorld())) {
            p.sendMessage(TAG + ChatColor.RED + "两个角不在同一世界，请重新点选第 1 角");
            sel.first = null;
            return;
        }
        selections.remove(p.getUniqueId());
        Location f = sel.first;
        applyArea(m, b.getWorld().getName(), f.getBlockX(), f.getBlockY(), f.getBlockZ(),
                b.getX(), b.getY(), b.getZ(), p);
    }

    public boolean hasSelection(Player p) { return selections.containsKey(p.getUniqueId()); }

    public Mine mineAt(Location l) {
        for (Mine m : mines.values()) if (m.contains(l)) return m;
        return null;
    }

    /** 只按 XZ 判断是否在某档矿场平面范围内（用于底层石砖地板保护） */
    public Mine mineAtXZ(Location l) {
        if (l == null || l.getWorld() == null) return null;
        for (Mine m : mines.values()) {
            if (!m.world.equals(l.getWorld().getName())) continue;
            if (l.getBlockX() >= m.minX && l.getBlockX() <= m.maxX
                    && l.getBlockZ() >= m.minZ && l.getBlockZ() <= m.maxZ) return m;
        }
        return null;
    }

    /** OP 手持管理杖：点矿场方块直接打开管理菜单 / 重置 / 看状态 */
    @EventHandler
    public void onWand(PlayerInteractEvent e) {
        Player p = e.getPlayer();
        if (selections.containsKey(p.getUniqueId())) return;
        if (!isAdmin(p)) return;
        Action act = e.getAction();
        boolean left = act == Action.LEFT_CLICK_BLOCK;
        boolean right = act == Action.RIGHT_CLICK_BLOCK;
        if (!left && !right) return;
        ItemStack hand = e.getItem();
        if (hand == null || hand.getType() != adminTool) return;
        Block b = e.getClickedBlock();
        if (b == null) return;
        e.setCancelled(true);
        Mine m = mineAt(b.getLocation());
        if (m == null) {
            openWand(p); // 非矿场处：打开选档→选区域方式菜单，手机全程点选
            return;
        }
        if (right && p.isSneaking()) {
            queueReset(m, true, "OP 管理杖重置");
            p.sendMessage(TAG + ChatColor.GREEN + "[" + m.id + "档] 已开始重置");
        } else {
            openAdmin(p, m); // 手机轻点 / 长按都直接打开该档管理面板
        }
    }

    /** 非管理员只能挖 1-6 档矿场范围内的方块，范围外一切结构受保护 */
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onBreakOutside(BlockBreakEvent e) {
        Player p = e.getPlayer();
        if (!voidWorld.enabled) return;
        Block b = e.getBlock();
        if (!voidWorld.worldName.equals(b.getWorld().getName())) return;
        // 矿场最底下一层石砖是防掉落地板，任何人都禁止挖（含管理员）
        if (b.getY() == VoidWorld.SURFACE_Y && mineAtXZ(b.getLocation()) != null
                && (b.getType() == Material.STONE_BRICKS || b.getType() == Material.GRASS_BLOCK)) {
            e.setCancelled(true);
            p.sendMessage(TAG + ChatColor.RED + "矿场底层石砖是安全地板，禁止挖掘（防止掉入虚空）");
            return;
        }
        // 入口边界与离开按钮受保护，任何人都不能拆（点击门口石头按钮才能出去）
        if (voidWorld.isGateBlock(b) || voidWorld.isGateButton(b)) {
            e.setCancelled(true);
            p.sendMessage(TAG + ChatColor.RED + "这是矿场入口边界/离开按钮，不能破坏；请点击门口的石头按钮出去");
            return;
        }
        // 矿场封顶受保护，任何人都不能拆（防止从顶部翻出或掉出清空）
        if (voidWorld.isRoofBlock(b)) {
            e.setCancelled(true);
            p.sendMessage(TAG + ChatColor.RED + "这是矿场顶部封盖，不能破坏；请点击门口的石头按钮出去");
            return;
        }
        // 机器人产出箱受保护，不能挖（否则会丢失箱内矿物）
        if (shop.isBotChest(b.getLocation())) {
            e.setCancelled(true);
            p.sendMessage(TAG + ChatColor.RED + "这是机器人产出箱，只能打开取走矿物，不能破坏");
            return;
        }
        // 讲台 / 木桶 / 中心工具商店受保护，不能挖
        if (shop.kindAt(b.getLocation()) != null) {
            e.setCancelled(true);
            p.sendMessage(TAG + ChatColor.RED + "这是矿场商店方块，不能破坏");
            return;
        }
        // 中心钓鱼池塘（池沿、水、池底、收购桶）受保护，不能挖
        if (voidWorld.isPondBlock(b)) {
            e.setCancelled(true);
            p.sendMessage(TAG + ChatColor.RED + "这是中心钓鱼池塘，不能破坏");
            return;
        }
        if (isAdmin(p)) return;
        if (mineAt(b.getLocation()) != null) return;
        e.setCancelled(true);
        long now = System.currentTimeMillis();
        Long last = outsideWarn.get(p.getUniqueId());
        if (last == null || now - last > 1500L) {
            outsideWarn.put(p.getUniqueId(), now);
            p.sendMessage(TAG + ChatColor.RED + "矿场范围外禁止挖掘，只能在 1-6 档矿场区域内挖方块"
                    + ChatColor.GRAY + "（管理员除外）");
        }
    }

    @EventHandler
    public void onPlace(BlockPlaceEvent e) {
        if (allowPlace) return;
        if (bots.levelOf(e.getItemInHand()) > 0) return; // 机器人放置由 MineBot 单独校验（仅矿场内可放）
        Player p = e.getPlayer();
        Location l = e.getBlock().getLocation();
        Mine m = mineAt(l);
        if (m != null) {
            e.setCancelled(true);
            p.sendMessage(TAG + ChatColor.RED + "矿场区域内禁止放置方块，以免影响自动重置");
            return;
        }
        if (voidWorld.enabled && voidWorld.worldName.equals(l.getWorld().getName()) && !isAdmin(p)) {
            e.setCancelled(true);
            p.sendMessage(TAG + ChatColor.RED + "矿场范围外禁止放置方块（管理员除外）");
        }
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        Mine.BACK.remove(e.getPlayer().getUniqueId());
        selections.remove(e.getPlayer().getUniqueId());
        outsideWarn.remove(e.getPlayer().getUniqueId());
        voidWorld.forget(e.getPlayer());
    }
}
