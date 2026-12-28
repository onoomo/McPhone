package me.limesugar.gambler;

import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.*;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryAction;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryType;
import org.bukkit.event.player.PlayerFishEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerPortalEvent;
import org.bukkit.World;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.util.*;

/**
 * GamblerPaper —— 类 Gambler 的 Paper 26.4 互通服实现。
 * 完全服务端运行，Java 版与 Geyser 基岩版共用同一套共享钱包、工作赚钱、
 * 老虎机 / 轮盘 / 刮刮卡 / 股票 / 动物赛跑玩法，无需客户端安装任何 Mod。
 */
public class GamblerPaper extends JavaPlugin implements Listener {

    public static final String TAG = ChatColor.AQUA + "[Gambler] " + ChatColor.RESET;
    public static final NamespacedKey SCRATCH_KEY = new NamespacedKey("gamblerpaper", "scratch_card");
    public static final NamespacedKey AURA_KEY = new NamespacedKey("gamblerpaper", "lucky_aura");
    public static final NamespacedKey MENU_KEY = new NamespacedKey("gamblerpaper", "gambler_menu");
    public static final long AURA_MS = 180_000L; // 幸运光环持续 3 分钟
    public static final double AURA_COST = Shop.AURA_PRICE; // 商店高价值商品统一价

    public String world = "gambler"; // Gambler 玩法只在此世界开放，主世界完全不受影响
    /** 硬隔离世界：Gambler 的消息/玩法/股市快报永不进入这些世界（默认排除独立矿场世界 minevoid） */
    public final Set<String> excludedWorlds = new HashSet<>(Set.of("minevoid"));
    public double wallet = 1000.0;
    public boolean gameOn = true;
    public boolean potionOn = true;
    public int insurance = 0; // 团队保险剩余次数（原版 Insurance）
    public final Set<String> unlocks = new HashSet<>(); // 全队一次性付费解锁（原版 UnlockKey）
    public final Set<UUID> insuredDeaths = new HashSet<>(); // 本次死亡已用保险的玩家
    public final Map<UUID, Set<String>> owned = new HashMap<>(); // 个人已购执照 / 天赋
    public final Map<UUID, Stats> stats = new HashMap<>();
    public final Map<UUID, Set<String>> jobs = new HashMap<>();
    /** 与 Gambler 原 Mod 一致的 10 只股票：代码 -> 初始价 / 价格区间下限 / 上限 */
    public static final LinkedHashMap<String, double[]> STOCK_DEFS = new LinkedHashMap<>();

    /** 伐木执照自动补种：原木/树皮 -> 对应树苗（26.4 含苍白橡木、杨树、红树） */
    private static final Map<Material, Material> SAPLING_OF = Map.ofEntries(
        Map.entry(Material.OAK_LOG, Material.OAK_SAPLING),
        Map.entry(Material.OAK_WOOD, Material.OAK_SAPLING),
        Map.entry(Material.SPRUCE_LOG, Material.SPRUCE_SAPLING),
        Map.entry(Material.SPRUCE_WOOD, Material.SPRUCE_SAPLING),
        Map.entry(Material.BIRCH_LOG, Material.BIRCH_SAPLING),
        Map.entry(Material.BIRCH_WOOD, Material.BIRCH_SAPLING),
        Map.entry(Material.JUNGLE_LOG, Material.JUNGLE_SAPLING),
        Map.entry(Material.JUNGLE_WOOD, Material.JUNGLE_SAPLING),
        Map.entry(Material.ACACIA_LOG, Material.ACACIA_SAPLING),
        Map.entry(Material.ACACIA_WOOD, Material.ACACIA_SAPLING),
        Map.entry(Material.DARK_OAK_LOG, Material.DARK_OAK_SAPLING),
        Map.entry(Material.DARK_OAK_WOOD, Material.DARK_OAK_SAPLING),
        Map.entry(Material.MANGROVE_LOG, Material.MANGROVE_PROPAGULE),
        Map.entry(Material.MANGROVE_WOOD, Material.MANGROVE_PROPAGULE),
        Map.entry(Material.CHERRY_LOG, Material.CHERRY_SAPLING),
        Map.entry(Material.CHERRY_WOOD, Material.CHERRY_SAPLING),
        Map.entry(Material.PALE_OAK_LOG, Material.PALE_OAK_SAPLING),
        Map.entry(Material.PALE_OAK_WOOD, Material.PALE_OAK_SAPLING),
        Map.entry(Material.POPLAR_LOG, Material.POPLAR_SAPLING),
        Map.entry(Material.POPLAR_WOOD, Material.POPLAR_SAPLING)
    );
    static {
        STOCK_DEFS.put("DIAM",   new double[]{450, 300, 900});   // 钻石
        STOCK_DEFS.put("IRON",   new double[]{120,  80, 200});   // 铁锭
        STOCK_DEFS.put("GOLD",   new double[]{125, 110, 400});   // 金锭
        STOCK_DEFS.put("COAL",   new double[]{ 45,  30,  80});   // 煤炭
        STOCK_DEFS.put("FLINT",  new double[]{ 40,  15,  60});   // 燧石
        STOCK_DEFS.put("STEAK",  new double[]{ 55,  40,  80});   // 牛排
        STOCK_DEFS.put("WOOD",   new double[]{ 35,  20,  50});   // 橡木原木
        STOCK_DEFS.put("OBSID",  new double[]{150,  60, 250});   // 黑曜石
        STOCK_DEFS.put("BLAZE",  new double[]{240, 240, 800});   // 烈焰棒
        STOCK_DEFS.put("PEARL",  new double[]{310, 310, 900});   // 末影珍珠
    }
    public final Map<String, Double> stocks = new LinkedHashMap<>();
    public final Map<String, Double> prevStocks = new HashMap<>();
    public final Map<String, List<Double>> stockHistory = new HashMap<>();
    public final Map<UUID, Integer> streak = new HashMap<>();
    public final Map<UUID, Integer> woodStreak = new HashMap<>();
    public final Map<UUID, Integer> fishStreak = new HashMap<>();
    public final Map<UUID, Integer> heat = new HashMap<>();
    public final Map<UUID, Long> lastAct = new HashMap<>();
    public final Map<UUID, Long> auraUntil = new HashMap<>();
    public Games games;
    public Shop shop;
    public Menu menu;
    private File dataFile;
    private long lastStockTick = 0;

    public static class Stats {
        public double earned, spent;
        public double net() { return earned - spent; }
    }

    @Override
    public void onEnable() {
        dataFile = new File(getDataFolder(), "data.yml");
        getDataFolder().mkdirs();
        loadWorldConfig();
        load();
        // 清理旧版 4 只测试股，切换为原 Mod 同款 10 只
        for (String old : List.of("SITC", "EMRL", "REDS")) { stocks.remove(old); prevStocks.remove(old); stockHistory.remove(old); }
        for (Map.Entry<String, double[]> e : STOCK_DEFS.entrySet()) {
            double[] d = e.getValue();
            stocks.putIfAbsent(e.getKey(), d[0]);
            stocks.put(e.getKey(), clampStock(e.getKey(), stocks.get(e.getKey())));
            prevStocks.putIfAbsent(e.getKey(), stocks.get(e.getKey()));
            stockHistory.computeIfAbsent(e.getKey(), k -> new ArrayList<>(List.of(stocks.get(k))));
        }
        // 老存档迁移：1.0.3 之前 50 币买工作证即带天赋，升级后保留已购执照与天赋，体验不倒退
        migrateLegacyJobs();
        games = new Games(this);
        shop = new Shop(this);
        menu = new Menu(this);
        Bukkit.getPluginManager().registerEvents(this, this);
        Bukkit.getPluginManager().registerEvents(games, this);
        Bukkit.getPluginManager().registerEvents(shop, this);
        Bukkit.getPluginManager().registerEvents(menu, this);
        Objects.requireNonNull(getCommand("gambler")).setExecutor(this::onCommand);
        // 每分钟股价波动 + 每 3 分钟药水抽奖 + 每 5 分钟自动保存
        Bukkit.getScheduler().runTaskTimer(this, this::tickStocks, 1200L, 1200L);
        Bukkit.getScheduler().runTaskTimer(this, this::potionLottery, 3600L, 3600L);
        Bukkit.getScheduler().runTaskTimer(this, this::save, 6000L, 6000L);
        Bukkit.getScheduler().runTaskTimer(this, this::tickAura, 20L, 10L); // 每 0.5 秒扫描 6 格秒杀
        Bukkit.getScheduler().runTaskTimer(this, () -> {
            for (Player p : Bukkit.getOnlinePlayers()) if (inWorld(p)) menu.refreshMenuItem(p);
        }, 100L, 100L); // 每 5 秒刷新菜单时钟上的「我的钱」
        World target = Bukkit.getWorld(world);
        if (target == null)
            getLogger().warning("指定世界 \"" + world + "\" 不存在：玩法暂不开放。请创建该世界，或用 /gambler world <世界名> 指定");
        getLogger().info("GamblerPaper 1.2.0 已启用（仅限世界 \"" + world + "\"）");
    }

    @Override
    public void onDisable() { save(); }

    // ---------- 世界白名单 ----------

    private void loadWorldConfig() {
        excludedWorlds.add("minevoid");
        File f = new File(getDataFolder(), "config.yml");
        if (f.isFile()) {
            YamlConfiguration y = YamlConfiguration.loadConfiguration(f);
            String w = y.getString("world", "gambler");
            if (w != null && !w.isBlank()) world = w.trim();
            if (y.isList("exclude-worlds")) {
                for (String ex : y.getStringList("exclude-worlds")) {
                    if (ex != null && !ex.isBlank()) excludedWorlds.add(ex.trim());
                }
            }
        }
        // 自动读取 RandomMinePaper 的独立虚空世界名，改名也能自动隔离
        org.bukkit.plugin.Plugin rmp = Bukkit.getPluginManager().getPlugin("RandomMinePaper");
        if (rmp != null && rmp.getConfig().getBoolean("void-world.enabled", true)) {
            String vw = rmp.getConfig().getString("void-world.name", "minevoid");
            if (vw != null && !vw.isBlank()) excludedWorlds.add(vw.trim());
        }
        saveWorldConfig();
    }

    private void saveWorldConfig() {
        try {
            YamlConfiguration y = new YamlConfiguration();
            y.set("world", world);
            y.set("exclude-worlds", new ArrayList<>(excludedWorlds));
            y.set("comment", "Gambler 玩法仅在此世界开放；主世界与其他世界完全不受影响。exclude-worlds 为硬隔离世界，股市快报等一切消息永不进入。也可 OP 输入 /gambler world <世界名> 修改");
            y.save(new File(getDataFolder(), "config.yml"));
        } catch (Exception e) { getLogger().warning("保存 world 配置失败：" + e.getMessage()); }
    }

    public boolean isExcluded(World w) {
        if (w == null) return false;
        for (String ex : excludedWorlds) if (w.getName().equalsIgnoreCase(ex)) return true;
        return false;
    }

    public boolean inWorld(Player p) { return p != null && inWorld(p.getWorld()); }
    public boolean inWorld(World w) { return w != null && !isExcluded(w) && w.getName().equalsIgnoreCase(world); }

    /** 玩法入口统一世界校验：不在指定世界时提示并返回 false */
    public boolean requireWorld(Player p) {
        if (inWorld(p)) return true;
        p.sendMessage(TAG + ChatColor.YELLOW + "Gambler 玩法仅在「" + world + "」世界开放，请前往该世界后再使用");
        return false;
    }

    // ---------- 持久化 ----------

    private void load() {
        if (!dataFile.isFile()) return;
        try {
            YamlConfiguration y = YamlConfiguration.loadConfiguration(dataFile);
            wallet = y.getDouble("wallet", 1000.0);
            gameOn = y.getBoolean("gameOn", true);
            potionOn = y.getBoolean("potionOn", true);
            insurance = y.getInt("insurance", 0);
            unlocks.addAll(y.getStringList("unlocks"));
            ConfigurationSection ps = y.getConfigurationSection("players");
            if (ps != null) for (String k : ps.getKeys(false)) {
                UUID id = UUID.fromString(k);
                Stats s = new Stats();
                s.earned = ps.getDouble(k + ".earned");
                s.spent = ps.getDouble(k + ".spent");
                stats.put(id, s);
                List<String> jl = ps.getStringList(k + ".jobs");
                jobs.put(id, new HashSet<>(jl));
                owned.put(id, new HashSet<>(ps.getStringList(k + ".owned")));
            }
            ConfigurationSection ss = y.getConfigurationSection("stocks");
            if (ss != null) for (String k : ss.getKeys(false)) stocks.put(k, ss.getDouble(k));
            ConfigurationSection sp = y.getConfigurationSection("stockPrev");
            if (sp != null) for (String k : sp.getKeys(false)) prevStocks.put(k, sp.getDouble(k));
            ConfigurationSection sh = y.getConfigurationSection("stockHistory");
            if (sh != null) for (String k : sh.getKeys(false)) stockHistory.put(k, new ArrayList<>(sh.getDoubleList(k)));
        } catch (Exception e) { getLogger().warning("读取存档失败：" + e.getMessage()); }
    }

    public void save() {
        try {
            YamlConfiguration y = new YamlConfiguration();
            y.set("wallet", wallet);
            y.set("gameOn", gameOn);
            y.set("potionOn", potionOn);
            y.set("insurance", insurance);
            y.set("unlocks", new ArrayList<>(unlocks));
            for (Map.Entry<UUID, Stats> e : stats.entrySet()) {
                String k = e.getKey().toString();
                y.set("players." + k + ".earned", e.getValue().earned);
                y.set("players." + k + ".spent", e.getValue().spent);
                y.set("players." + k + ".jobs", new ArrayList<>(jobs.getOrDefault(e.getKey(), Collections.emptySet())));
                y.set("players." + k + ".owned", new ArrayList<>(owned.getOrDefault(e.getKey(), Collections.emptySet())));
            }
            for (Map.Entry<String, Double> e : stocks.entrySet()) y.set("stocks." + e.getKey(), e.getValue());
            for (Map.Entry<String, Double> e : prevStocks.entrySet()) y.set("stockPrev." + e.getKey(), e.getValue());
            for (Map.Entry<String, List<Double>> e : stockHistory.entrySet()) y.set("stockHistory." + e.getKey(), e.getValue());
            y.save(dataFile);
        } catch (Exception e) { getLogger().warning("保存存档失败：" + e.getMessage()); }
    }

    public Stats stats(UUID id) { return stats.computeIfAbsent(id, k -> new Stats()); }
    public boolean hasJob(UUID id, String job) { return jobs.getOrDefault(id, Collections.emptySet()).contains(job); }
    public boolean owns(UUID id, String goodId) { return owned.getOrDefault(id, Collections.emptySet()).contains(goodId); }
    public void grantJob(UUID id, String job) { jobs.computeIfAbsent(id, k -> new HashSet<>()).add(job); }

    /** 老玩家 1.0.3 花 50 币买的工作证自带天赋，升级到商店版后直接补发对应执照与天赋 */
    private void migrateLegacyJobs() {
        Map<String, String[]> m = Map.of(
            "hunter", new String[]{"demon_hunter", "outlaw"},
            "lumberjack", new String[]{"lumberjack", "clear_cut"},
            "miner", new String[]{"miner", "core_miner"},
            "fisherman", new String[]{"fisher", "super_bait"});
        for (Map.Entry<UUID, Set<String>> e : jobs.entrySet()) {
            Set<String> o = owned.computeIfAbsent(e.getKey(), k -> new HashSet<>());
            for (String j : e.getValue()) {
                String[] pair = m.get(j);
                if (pair != null) { o.add(pair[0]); o.add(pair[1]); }
            }
        }
    }

    /** 赚钱并计入个人净收益；节流提示避免刷屏 */
    public void earn(Player p, double amount, String reason) {
        if (amount <= 0) return;
        wallet += amount;
        Stats s = stats(p.getUniqueId());
        s.earned += amount;
        if (throttle(p.getUniqueId(), 1500)) {
            p.sendMessage(TAG + ChatColor.GREEN + "+" + fmt(amount) + " Sitcoins" +
                ChatColor.GRAY + "（" + reason + "，团队钱包 " + fmt(wallet) + "）");
        }
    }

    public boolean spend(Player p, double amount) {
        if (amount <= 0) return true;
        if (wallet < amount) {
            p.sendMessage(TAG + ChatColor.RED + "团队钱包不足（需要 " + fmt(amount) + "，当前 " + fmt(wallet) + "）");
            return false;
        }
        wallet -= amount;
        stats(p.getUniqueId()).spent += amount;
        return true;
    }

    public void payout(Player p, double amount) {
        wallet += amount;
        stats(p.getUniqueId()).earned += amount;
    }

    private boolean throttle(UUID id, long ms) {
        long now = System.currentTimeMillis();
        if (now - lastAct.getOrDefault(id, 0L) < ms) return false;
        lastAct.put(id, now);
        return true;
    }

    public static String fmt(double v) { return String.format(Locale.US, "%.0f", v); }

    /** 价格钳制到该股允许区间 */
    public static double clampStock(String k, double v) {
        double[] d = STOCK_DEFS.get(k);
        if (d == null) return Math.max(5, v);
        return Math.round(Math.max(d[1], Math.min(d[2], v)) * 10) / 10.0;
    }

    /** 相对上一次刷新的涨跌幅（%） */
    public double stockPct(String k) {
        double prev = prevStocks.getOrDefault(k, stocks.getOrDefault(k, 1.0));
        if (prev <= 0) return 0;
        return (stocks.getOrDefault(k, 0.0) - prev) / prev * 100.0;
    }

    /** 带颜色的涨跌文本，例如 ▲+3.5% / ▼-8.2% / —0.0% */
    public String trendText(String k) {
        double pct = stockPct(k);
        if (pct >= 0.05) return ChatColor.GREEN + "▲+" + String.format(Locale.US, "%.1f%%", pct) + ChatColor.RESET;
        if (pct <= -0.05) return ChatColor.RED + "▼" + String.format(Locale.US, "%.1f%%", pct) + ChatColor.RESET;
        return ChatColor.GRAY + "—0.0%" + ChatColor.RESET;
    }

    /** 最近 5 次走势箭头，一眼看出涨跌趋势 */
    public String historyArrows(String k) {
        List<Double> h = stockHistory.get(k);
        if (h == null || h.size() < 2) return ChatColor.GRAY + "—";
        StringBuilder sb = new StringBuilder();
        int from = Math.max(1, h.size() - 5);
        for (int i = from; i < h.size(); i++) {
            double diff = h.get(i) - h.get(i - 1);
            sb.append(diff > 0.01 ? ChatColor.GREEN + "▲"
                : diff < -0.01 ? ChatColor.RED + "▼" : ChatColor.GRAY + "—");
        }
        return sb.append(ChatColor.RESET).toString();
    }

    /** 记录一次价格变动并维护最近 10 次走势 */
    public void recordStock(String k, double oldPrice, double newPrice) {
        prevStocks.put(k, oldPrice);
        List<Double> h = stockHistory.computeIfAbsent(k, x -> new ArrayList<>());
        h.add(newPrice);
        while (h.size() > 10) h.remove(0);
    }

    /** 聊天行情表：不用打开菜单也能看全部涨跌 */
    public void sendMarketReport(org.bukkit.command.CommandSender s) {
        s.sendMessage(ChatColor.AQUA + "════ 📈 Sitcoins 股市行情（每分钟刷新）════");
        for (String k : STOCK_DEFS.keySet()) {
            double[] d = STOCK_DEFS.get(k);
            s.sendMessage(ChatColor.GOLD + k + ChatColor.WHITE + " " + fmt(stocks.getOrDefault(k, d[0])) + " 币  "
                + trendText(k) + ChatColor.GRAY + "  近5次 " + historyArrows(k)
                + ChatColor.DARK_GRAY + "  [" + fmt(d[1]) + "~" + fmt(d[2]) + "]");
        }
        s.sendMessage(ChatColor.GRAY + "首次进入下界/末地会引发暴涨暴跌；/gambler stock 打开交易菜单");
    }

    // ---------- 工作赚钱 ----------

    @EventHandler
    public void onKill(EntityDeathEvent e) {
        if (!gameOn || !inWorld(e.getEntity().getWorld())) return;
        Player p = e.getEntity().getKiller();
        if (p == null || !hasJob(p.getUniqueId(), "hunter")) return;
        if (e.getEntity() instanceof Monster || e.getEntity() instanceof Slime || e.getEntity() instanceof Phantom) {
            // 【Outlaw 亡命之徒】商店天赋：血量低于 2 颗心（<=4 HP）时杀怪 3 倍
            boolean outlaw = owns(p.getUniqueId(), "outlaw") && p.getHealth() <= 4.0;
            double v = (3 + new Random().nextInt(6)) * (outlaw ? 3.0 : 1.0);
            earn(p, v, outlaw ? "猎魔执照【亡命之徒 3×】" : "猎魔执照");
            if (outlaw) p.sendMessage(TAG + ChatColor.RED + "【亡命之徒】残血反杀 +" + fmt(v) + " 币！");
        }
    }

    @EventHandler
    public void onBreak(BlockBreakEvent e) {
        if (!gameOn || !inWorld(e.getBlock().getWorld())) return;
        Player p = e.getPlayer();
        UUID id = p.getUniqueId();
        Material m = e.getBlock().getType();
        // 原版一次性付费解锁：砍树 / 挖矿 / 末影水晶
        if (m.name().endsWith("_LOG") || m.name().endsWith("_WOOD")) {
            if (!shop.requireUnlock(p, "CHOP_TREE")) { e.setCancelled(true); return; }
        }
        if (m.name().endsWith("_ORE")) {
            if (!shop.requireUnlock(p, "MINE")) { e.setCancelled(true); return; }
        }
        if (m == Material.END_CRYSTAL && !shop.requireUnlock(p, "BREAK_CRYSTAL")) {
            e.setCancelled(true); return;
        }
        Random r = new Random();
        if (m.name().endsWith("_LOG") && hasJob(id, "lumberjack")) {
            // 【Clear Cut 清场伐木】商店天赋：连砍倍率最高 50×，10 连后有概率惊动两只熊
            boolean clearCut = owns(id, "clear_cut");
            int c = woodStreak.merge(id, 1, Integer::sum);
            fishStreak.remove(id);
            double mult = clearCut ? 1 + Math.min(c - 1, 49) : 1;
            earn(p, 2 * mult, "伐木执照" + (clearCut ? "【清场伐木 ×" + fmt(mult) + "】" : ""));
            replant(e.getBlock(), m);
            if (clearCut && c >= 10 && r.nextDouble() < 0.08) {
                org.bukkit.Location loc = e.getBlock().getLocation().add(1.5, 0.5, 1.5);
                for (int i = 0; i < 2; i++)
                    e.getBlock().getWorld().spawnEntity(loc, org.bukkit.entity.EntityType.POLAR_BEAR);
                p.sendMessage(TAG + ChatColor.RED + "【清场伐木】连砍惊动了 2 只熊！");
            }
        } else if (m.name().endsWith("_ORE") && hasJob(id, "miner")) {
            // 【Core Miner 核心矿工】商店天赋：深度加成翻倍，热量累积满格着火
            boolean coreMiner = owns(id, "core_miner");
            int depth = Math.max(0, 64 - e.getBlock().getY());
            double bonus = coreMiner ? 2 + depth / 5.0 : 2;
            if (coreMiner) {
                int h = heat.merge(id, 1, Integer::sum);
                if (h >= 30) {
                    heat.put(id, 0);
                    p.setFireTicks(120);
                    p.sendMessage(TAG + ChatColor.RED + "【核心矿工】热量爆表，你着火了！稍作休息再挖吧");
                }
            }
            earn(p, bonus, "矿工执照" + (coreMiner ? "【核心矿工 深度 +" + fmt(bonus) + "】" : ""));
        }
        // 树皮块（_WOOD）也补种，但不额外算伐木收益，避免刷钱
        if (hasJob(id, "lumberjack") && m.name().endsWith("_WOOD")) replant(e.getBlock(), m);
    }

    /** 伐木执照：砍掉树干后 1 tick 在原位补种对应树苗，保证树林与收益可持续 */
    private void replant(org.bukkit.block.Block b, Material log) {
        Material sap = SAPLING_OF.get(log);
        if (sap == null) return;
        org.bukkit.Location loc = b.getLocation();
        Bukkit.getScheduler().runTask(this, () -> {
            org.bukkit.block.Block cur = loc.getBlock();
            if (cur.getType().isAir() || cur.isReplaceable()) cur.setType(sap);
        });
    }

    @EventHandler
    public void onFish(PlayerFishEvent e) {
        if (!gameOn || !inWorld(e.getPlayer()) || e.getState() != PlayerFishEvent.State.CAUGHT_FISH) return;
        Player p = e.getPlayer();
        UUID id = p.getUniqueId();
        if (!hasJob(id, "fisherman")) return;
        // 【Super Bait 超级诱饵】商店天赋：连钓倍率大幅提高，有几率钓上怪物
        boolean superBait = owns(id, "super_bait");
        int c = fishStreak.merge(id, 1, Integer::sum);
        woodStreak.remove(id);
        double mult = superBait ? 1 + Math.min(c - 1, 20) * 0.5 : 1;
        earn(p, 4 * mult, "渔夫执照" + (superBait ? "【超级诱饵 ×" + String.format(Locale.US, "%.1f", mult) + "】" : ""));
        if (superBait && new Random().nextDouble() < 0.12) {
            org.bukkit.Location loc = p.getLocation().add(new Random().nextDouble() * 2 - 1, 0.2, new Random().nextDouble() * 2 - 1);
            org.bukkit.entity.EntityType mob = new Random().nextBoolean()
                ? org.bukkit.entity.EntityType.ZOMBIE : org.bukkit.entity.EntityType.DROWNED;
            p.getWorld().spawnEntity(loc, mob);
            p.sendMessage(TAG + ChatColor.RED + "【超级诱饵】钓上来一只怪物！");
        }
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        Player p = e.getPlayer();
        stats(p.getUniqueId());
        if (!inWorld(p)) { menu.takeMenuItem(p); return; }
        menu.giveMenuItem(p);
        p.sendMessage(TAG + ChatColor.GOLD + "欢迎来到 Gambler 互通服！" +
            ChatColor.GRAY + " 团队钱包 " + fmt(wallet) + " Sitcoins");
        p.sendMessage(TAG + ChatColor.AQUA + "右键背包里的「✦ Gambler 菜单 ✦」或输入 /gambler，直接进入玩法 / 商店 / 股票入口");
    }

    /** 进入指定世界补发菜单时钟，离开则收回；主世界背包不放 Gambler 物品 */
    @EventHandler
    public void onChangedWorld(PlayerChangedWorldEvent e) {
        Player p = e.getPlayer();
        if (inWorld(p)) {
            menu.giveMenuItem(p);
            menu.refreshMenuItem(p);
        } else {
            menu.takeMenuItem(p);
            auraUntil.remove(p.getUniqueId());
            p.setGlowing(false);
        }
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        UUID id = e.getPlayer().getUniqueId();
        streak.remove(id);
        woodStreak.remove(id);
        fishStreak.remove(id);
        heat.remove(id);
        lastAct.remove(id);
    }

    @EventHandler
    public void onPortal(PlayerPortalEvent e) {
        if (!gameOn || !inWorld(e.getFrom().getWorld())) return;
        String w = e.getTo() == null ? "" : e.getTo().getWorld().getName();
        boolean nether = w.toLowerCase().contains("nether");
        boolean end = w.toLowerCase().contains("end");
        if (nether && !shop.requireUnlock(e.getPlayer(), "ENTER_NETHER")) { e.setCancelled(true); return; }
        if (end && !shop.requireUnlock(e.getPlayer(), "ENTER_END")) { e.setCancelled(true); return; }
        // 首次进入下界/末地触发股市剧烈波动（模拟原 Mod 的市场事件）
        if (nether || end) {
            String key = e.getPlayer().getUniqueId() + ":" + w;
            if (!getConfig().getBoolean("visited." + key.replace('.', '_'), false)) {
                getConfig().set("visited." + key.replace('.', '_'), true);
                saveConfig();
                for (String s : STOCK_DEFS.keySet()) {
                    double old = stocks.getOrDefault(s, STOCK_DEFS.get(s)[0]);
                    double now = clampStock(s, old * (0.45 + new Random().nextDouble() * 1.4));
                    stocks.put(s, now);
                    recordStock(s, old, now);
                }
                String msg = TAG + ChatColor.YELLOW + e.getPlayer().getName() +
                    " 首次抵达 " + w + "，股市剧烈波动！" + marketHeadline();
                for (Player online : Bukkit.getOnlinePlayers()) if (inWorld(online)) online.sendMessage(msg);
            }
        }
    }

    // ---------- 刮刮卡：熔炉取产物时掉落，右键刮开 ----------

    @EventHandler
    public void onFurnaceTake(InventoryClickEvent e) {
        if (!gameOn || !(e.getWhoClicked() instanceof Player p) || !inWorld(p)) return;
        if (e.getInventory().getType() != InventoryType.FURNACE) return;
        if (e.getRawSlot() != 2 || e.getCurrentItem() == null) return;
        if (new Random().nextDouble() > 0.35) return;
        if (e.getAction() == InventoryAction.NOTHING || e.getClick() == ClickType.NUMBER_KEY) return;
        p.getInventory().addItem(scratchCard());
        p.sendMessage(TAG + ChatColor.AQUA + "获得一张「刮刮卡」，右键使用刮开！");
    }

    public ItemStack scratchCard() {
        ItemStack it = new ItemStack(Material.PAPER);
        ItemMeta m = it.getItemMeta();
        m.setDisplayName(ChatColor.GOLD + "★ 幸运刮刮卡 ★");
        m.setLore(List.of(ChatColor.GRAY + "右键刮开，三个相同图案即中奖", ChatColor.GRAY + "Java / 基岩通用"));
        m.getPersistentDataContainer().set(SCRATCH_KEY, PersistentDataType.BYTE, (byte) 1);
        it.setItemMeta(m);
        return it;
    }

    public boolean isScratch(ItemStack it) {
        if (it == null || !it.hasItemMeta()) return false;
        return it.getItemMeta().getPersistentDataContainer().has(SCRATCH_KEY, PersistentDataType.BYTE);
    }

    /** 对照原版 UnlockTargets.forUse 的方块 -> 解锁键映射 */
    private String unlockFor(Material m) {
        return switch (m) {
            case CRAFTING_TABLE -> "CRAFTING_TABLE";
            case FURNACE, BLAST_FURNACE, SMOKER -> "FURNACE";
            case CHEST, TRAPPED_CHEST, BARREL, ENDER_CHEST,
                 SHULKER_BOX, WHITE_SHULKER_BOX, ORANGE_SHULKER_BOX, MAGENTA_SHULKER_BOX,
                 LIGHT_BLUE_SHULKER_BOX, YELLOW_SHULKER_BOX, LIME_SHULKER_BOX, PINK_SHULKER_BOX,
                 GRAY_SHULKER_BOX, LIGHT_GRAY_SHULKER_BOX, CYAN_SHULKER_BOX, PURPLE_SHULKER_BOX,
                 BLUE_SHULKER_BOX, BROWN_SHULKER_BOX, GREEN_SHULKER_BOX, RED_SHULKER_BOX,
                 BLACK_SHULKER_BOX -> "CONTAINER";
            case ANVIL, CHIPPED_ANVIL, DAMAGED_ANVIL -> "ANVIL";
            case ENCHANTING_TABLE -> "ENCHANTING_TABLE";
            case BREWING_STAND -> "BREWING_STAND";
            case SMITHING_TABLE -> "SMITHING_TABLE";
            case STONECUTTER -> "STONECUTTER";
            case GRINDSTONE -> "GRINDSTONE";
            case LOOM -> "LOOM";
            case CARTOGRAPHY_TABLE -> "CARTOGRAPHY_TABLE";
            default -> null;
        };
    }

    @EventHandler
    public void onInteract(PlayerInteractEvent e) {
        if (!gameOn || !inWorld(e.getPlayer())) return;
        if (!e.getAction().name().contains("RIGHT_CLICK")) return;
        if (e.getClickedBlock() != null) {
            String need = unlockFor(e.getClickedBlock().getType());
            if (need != null && !shop.requireUnlock(e.getPlayer(), need)) {
                e.setCancelled(true);
                return;
            }
            // 右键工作台 = 打开「幸运工作台」（Java 与基岩通用）
            if (e.getClickedBlock().getType() == Material.CRAFTING_TABLE) {
                games.openCraft(e.getPlayer());
                return;
            }
        }
        if (e.getItem() == null) return;
        if (menu.isMenuItem(e.getItem())) {
            menu.refreshMenuItem(e.getPlayer());
            menu.open(e.getPlayer());
            return;
        }
        if (isAuraItem(e.getItem())) {
            ItemStack hand = e.getItem();
            hand.setAmount(hand.getAmount() - 1);
            activateAura(e.getPlayer());
            return;
        }
        if (isScratch(e.getItem())) scratch(e.getPlayer(), e);
    }

    @EventHandler
    public void onDragonHit(org.bukkit.event.entity.EntityDamageByEntityEvent e) {
        if (!gameOn || !inWorld(e.getEntity().getWorld()) || !(e.getEntity() instanceof org.bukkit.entity.EnderDragon)) return;
        if (!(e.getDamager() instanceof Player p)) return;
        if (!shop.requireUnlock(p, "FIGHT_DRAGON")) e.setCancelled(true);
    }

    @EventHandler
    public void onInteractEntity(org.bukkit.event.player.PlayerInteractEntityEvent e) {
        if (!gameOn || !inWorld(e.getPlayer())) return;
        Player p = e.getPlayer();
        if (p.getInventory().getItemInMainHand().getType() != Material.AIR) return;
        if (e.getRightClicked() instanceof Animals) games.openRace(p);
    }

    private void scratch(Player p, PlayerInteractEvent e) {
        ItemStack hand = e.getItem();
        hand.setAmount(hand.getAmount() - 1);
        String[] sym = {"🍒", "🍋", "⭐", "💎", "7️⃣"};
        String a = sym[new Random().nextInt(sym.length)];
        String b = sym[new Random().nextInt(sym.length)];
        String c = sym[new Random().nextInt(sym.length)];
        boolean win = a.equals(b) && b.equals(c);
        double pr = win ? (a.equals("💎") ? 150 : a.equals("7️⃣") ? 200 : 60) : 0;
        p.sendMessage(TAG + ChatColor.GOLD + "刮开：" + a + " " + b + " " + c);
        if (win) {
            payout(p, pr);
            p.sendMessage(TAG + ChatColor.GREEN + "★ 三个相同！赢得 " + fmt(pr) + " Sitcoins ★");
        } else {
            p.sendMessage(TAG + ChatColor.GRAY + "差一点，再试试～");
        }
    }

    // ---------- 股市 ----------

    /** 涨跌榜摘要：涨跌幅最大的一只涨股与一只跌股 */
    private String marketHeadline() {
        String up = null, down = null;
        double upPct = 0, downPct = 0;
        for (String k : STOCK_DEFS.keySet()) {
            double p = stockPct(k);
            if (p > upPct) { upPct = p; up = k; }
            if (p < downPct) { downPct = p; down = k; }
        }
        StringBuilder sb = new StringBuilder();
        if (up != null) sb.append(ChatColor.GREEN + "领涨 " + up + " ▲+" + String.format(Locale.US, "%.1f%%", upPct));
        if (down != null) sb.append(ChatColor.GRAY + " ｜ " + ChatColor.RED + "领跌 " + down + " ▼" + String.format(Locale.US, "%.1f%%", downPct));
        return sb.toString();
    }

    private void tickStocks() {
        lastStockTick = System.currentTimeMillis();
        Random r = new Random();
        for (String k : STOCK_DEFS.keySet()) {
            double old = stocks.getOrDefault(k, STOCK_DEFS.get(k)[0]);
            double delta = (r.nextDouble() - 0.48) * 0.14;
            double now = clampStock(k, old * (1 + delta));
            stocks.put(k, now);
            recordStock(k, old, now);
        }
        // 股市快报只发给 Gambler 指定世界，且硬排除矿场虚空世界（minevoid 等）永不接收
        List<Player> here = new ArrayList<>();
        for (Player p : Bukkit.getOnlinePlayers())
            if (inWorld(p) && !isExcluded(p.getWorld())) { games.refreshStock(p); here.add(p); }
        if (!here.isEmpty())
            for (Player p : here) p.sendMessage(TAG + ChatColor.AQUA + "📈 股市快报：" + marketHeadline() + ChatColor.GRAY + "（/gambler stock 查看全部）");
    }

    // ---------- 幸运光环：免疫全部伤害 + 半径 6 格秒杀敌对生物 ----------

    public boolean isAura(UUID id) {
        Long until = auraUntil.get(id);
        return until != null && until > System.currentTimeMillis();
    }

    /** 生成可右键激活的光环道具（基岩端也能直接点） */
    public ItemStack auraItem() {
        ItemStack it = new ItemStack(Material.CLOCK);
        ItemMeta meta = it.getItemMeta();
        meta.setDisplayName(ChatColor.AQUA + "✦ 幸运光环 ✦");
        meta.setLore(List.of(
            ChatColor.GREEN + "右键激活：免疫伤害 + 6 格秒杀",
            ChatColor.GRAY + "持续 3 分钟 · Java / 基岩通用"));
        meta.getPersistentDataContainer().set(AURA_KEY, PersistentDataType.BYTE, (byte) 1);
        it.setItemMeta(meta);
        return it;
    }

    public boolean isAuraItem(ItemStack it) {
        return it != null && it.hasItemMeta()
            && it.getItemMeta().getPersistentDataContainer().has(AURA_KEY, PersistentDataType.BYTE);
    }

    public void activateAura(Player p) {
        auraUntil.put(p.getUniqueId(), System.currentTimeMillis() + AURA_MS);
        p.setGlowing(true);
        p.sendMessage(TAG + ChatColor.AQUA + "✦ 幸运光环已激活：免疫全部伤害，半径 6 格敌对生物秒杀（3 分钟）");
    }

    @EventHandler
    public void onDamage(org.bukkit.event.entity.EntityDamageEvent e) {
        if (e.getEntity() instanceof Player p && inWorld(p) && isAura(p.getUniqueId())) e.setCancelled(true);
    }

    private void tickAura() {
        long now = System.currentTimeMillis();
        for (Player p : Bukkit.getOnlinePlayers()) {
            if (inWorld(p)) continue;
            if (auraUntil.remove(p.getUniqueId()) != null) p.setGlowing(false);
        }
        for (Player p : Bukkit.getOnlinePlayers()) {
            if (!inWorld(p)) continue;
            UUID id = p.getUniqueId();
            Long until = auraUntil.get(id);
            if (until == null) continue;
            if (until <= now) {
                auraUntil.remove(id);
                p.setGlowing(false);
                p.sendMessage(TAG + ChatColor.GRAY + "幸运光环已结束");
                continue;
            }
            p.setGlowing(true);
            int killed = 0;
            for (org.bukkit.entity.Entity en : p.getNearbyEntities(6, 6, 6)) {
                if (en instanceof org.bukkit.entity.Monster || en instanceof Slime || en instanceof Phantom) {
                    en.remove();
                    killed++;
                }
            }
            if (killed > 0) p.sendMessage(TAG + ChatColor.GREEN + "✦ 幸运光环秒杀了 " + killed + " 只敌对生物");
            p.getWorld().spawnParticle(org.bukkit.Particle.END_ROD, p.getLocation().add(0, 1, 0), 2, 0.6, 0.6, 0.6, 0.02);
        }
    }

    private void potionLottery() {
        if (!gameOn || !potionOn) return;
        org.bukkit.potion.PotionEffectType[] good = {
            org.bukkit.potion.PotionEffectType.SPEED, org.bukkit.potion.PotionEffectType.STRENGTH,
            org.bukkit.potion.PotionEffectType.REGENERATION, org.bukkit.potion.PotionEffectType.HASTE
        };
        org.bukkit.potion.PotionEffectType[] bad = {
            org.bukkit.potion.PotionEffectType.SLOWNESS, org.bukkit.potion.PotionEffectType.WEAKNESS,
            org.bukkit.potion.PotionEffectType.NAUSEA
        };
        Random r = new Random();
        for (Player p : Bukkit.getOnlinePlayers()) {
            if (!inWorld(p)) continue;
            boolean lucky = r.nextDouble() < 0.65;
            org.bukkit.potion.PotionEffectType t = lucky
                ? good[r.nextInt(good.length)] : bad[r.nextInt(bad.length)];
            p.addPotionEffect(new org.bukkit.potion.PotionEffect(t, 200, 0));
            p.sendMessage(TAG + (lucky ? ChatColor.GREEN + "★ 药水抽奖：获得「" : ChatColor.RED + "⚠ 药水抽奖：中招「")
                + t.getKey().getKey() + "」2 分钟");
        }
    }

    // ---------- 命令 ----------

    public boolean onCommand(org.bukkit.command.CommandSender sender,
                             org.bukkit.command.Command cmd, String label, String[] args) {
        if (!(sender instanceof Player p)) {
            sender.sendMessage("仅玩家可用");
            return true;
        }
        String sub = args.length == 0 ? "menu" : args[0].toLowerCase(Locale.US);
        boolean adminCmd = sub.equals("game") || sub.equals("money") || sub.equals("reload") || sub.equals("world");
        if (!adminCmd && !requireWorld(p)) return true;
        switch (sub) {
            case "menu", "gui" -> menu.open(p);
            case "help" -> help(p);
            case "bal", "balance", "钱包" -> p.sendMessage(TAG + ChatColor.GREEN + "团队共享钱包：" + fmt(wallet) +
                " Sitcoins" + ChatColor.GRAY + " ｜ 你：赚 " + fmt(stats(p.getUniqueId()).earned) +
                " / 花 " + fmt(stats(p.getUniqueId()).spent) + " / 净 " + fmt(stats(p.getUniqueId()).net()));
            case "top" -> top(p);
            case "shop", "store" -> shop.open(p, args.length > 1 ? Math.max(0, Math.min(Shop.PAGES - 1, (int) parse(args[1], 0))) : 0);
            case "unlock" -> shop.open(p, Shop.PAGE_UNLOCKS);
            case "job" -> job(p, args);
            case "slot" -> games.openSlot(p, args.length > 1 ? parse(args[1], 20) : 20);
            case "roulette" -> games.roulette(p, args);
            case "craft" -> games.openCraft(p);
            case "aura" -> {
                Shop.Entry aura = Shop.goods("lucky_aura");
                if (aura == null) return true;
                if (args.length > 1 && args[1].equalsIgnoreCase("give")) {
                    if (shop.buyGoods(p, aura, Shop.PAGE_GOODS)) return true;
                } else {
                    if (!spend(p, AURA_COST)) return true;
                    save();
                    activateAura(p);
                    p.sendMessage(TAG + ChatColor.GRAY + "（-" + fmt(AURA_COST) +
                        " Sitcoins，也可在 /gambler shop 购买可右键的光环道具）");
                }
            }
            case "stock" -> { sendMarketReport(p); games.openStock(p); }
            case "race" -> games.openRace(p);
            case "game" -> game(p, args);
            case "money" -> {
                if (!p.hasPermission("gambler.admin")) { p.sendMessage(TAG + ChatColor.RED + "需要 OP 权限"); return true; }
                if (args.length < 3) { p.sendMessage(TAG + "用法：/gambler money add|set <数额>"); return true; }
                double v = parse(args[2], 0);
                if (args[1].equalsIgnoreCase("set")) wallet = v;
                else wallet += v;
                save();
                p.sendMessage(TAG + ChatColor.GREEN + "钱包已更新为 " + fmt(wallet));
            }
            case "reload" -> {
                loadWorldConfig(); load(); save();
                p.sendMessage(TAG + ChatColor.GREEN + "配置与存档已重载（当前世界：" + world + "）");
            }
            case "world" -> {
                if (!p.hasPermission("gambler.admin")) { p.sendMessage(TAG + ChatColor.RED + "需要 OP 权限"); return true; }
                if (args.length < 2) {
                    p.sendMessage(TAG + ChatColor.AQUA + "当前 Gambler 开放世界：" + world +
                        ChatColor.GRAY + " ｜ 用法：/gambler world <世界名>");
                    return true;
                }
                World w = Bukkit.getWorld(args[1]);
                if (w == null) {
                    p.sendMessage(TAG + ChatColor.RED + "世界 \"" + args[1] + "\" 不存在，请先用 /mv create " + args[1] + " normal 创建");
                    return true;
                }
                if (isExcluded(w)) {
                    p.sendMessage(TAG + ChatColor.RED + "世界 \"" + w.getName() + "\" 是矿场硬隔离世界，禁止开启 Gambler 玩法（股市快报等消息不会进入）");
                    return true;
                }
                world = w.getName();
                saveWorldConfig();
                for (Player online : Bukkit.getOnlinePlayers()) {
                    if (inWorld(online)) menu.giveMenuItem(online); else menu.takeMenuItem(online);
                }
                p.sendMessage(TAG + ChatColor.GREEN + "Gambler 玩法已限定到世界 \"" + world + "\"（主世界不再生效）");
            }
            default -> p.sendMessage(TAG + ChatColor.RED + "未知子命令，输入 /gambler help");
        }
        return true;
    }

    private double parse(String s, double def) {
        try { return Math.max(0, Double.parseDouble(s)); } catch (Exception e) { return def; }
    }

    private void help(Player p) {
        p.sendMessage(ChatColor.AQUA + "════ Gambler 互通服玩法 ════");
        p.sendMessage(ChatColor.GREEN + "仅限世界「" + world + "」开放，主世界不受影响；团队共享 Sitcoins，Java 与基岩版通用：");
        p.sendMessage(ChatColor.YELLOW + "/gambler menu" + ChatColor.GRAY + " 打开主菜单（进服背包自带「Gambler 菜单」右键也可）");
        p.sendMessage(ChatColor.YELLOW + "/gambler shop" + ChatColor.GRAY + " 商店（4 执照 / 4 天赋 / 保险 / 末影箱 / 幸运光环 / 17 项解锁）｜ " +
            ChatColor.YELLOW + "/gambler unlock" + ChatColor.GRAY + " 功能解锁");
        p.sendMessage(ChatColor.YELLOW + "/gambler bal" + ChatColor.GRAY + " 查钱包 ｜ " +
            ChatColor.YELLOW + "/gambler top" + ChatColor.GRAY + " 净收益排行");
        p.sendMessage(ChatColor.YELLOW + "/gambler job hunter|lumberjack|miner|fisherman" + ChatColor.GRAY + " 快捷买执照");
        p.sendMessage(ChatColor.YELLOW + "/gambler slot [赌注]" + ChatColor.GRAY + " 5 轴老虎机（默认 20）");
        p.sendMessage(ChatColor.YELLOW + "/gambler roulette [赌注] red|black|green" + ChatColor.GRAY + " 幸运轮盘（2x/2x/14x）");
        p.sendMessage(ChatColor.YELLOW + "/gambler craft" + ChatColor.GRAY + " 幸运工作台（右键工作台也可，放物品押注+选目标+拉杆）");
        p.sendMessage(ChatColor.LIGHT_PURPLE + "/gambler aura" + ChatColor.GRAY + " 幸运光环（商店 " + fmt(AURA_COST) +
            " 币/3 分钟：免疫伤害+6 格秒杀）｜ " + ChatColor.YELLOW + "/gambler aura give" + ChatColor.GRAY + " 买可右键的光环道具");
        p.sendMessage(ChatColor.YELLOW + "/gambler stock" + ChatColor.GRAY + " 10 只股票行情+涨跌交易 ｜ " +
            ChatColor.YELLOW + "/gambler race" + ChatColor.GRAY + " 动物赛跑（也可空手右键动物）");
        p.sendMessage(ChatColor.GRAY + "熔炉取产物掉「刮刮卡」，右键刮开；每 3 分钟全员药水抽奖；团队保险保住背包。");
        p.sendMessage(ChatColor.GRAY + "OP：/gambler world <世界名> ｜ /gambler game start|stop|potion ｜ /gambler money add|set <数额>");
    }

    /** 兼容旧命令：映射到原版商店中的工作执照价格（200 / 400 / 600） */
    private void job(Player p, String[] args) {
        if (args.length < 2) {
            p.sendMessage(TAG + ChatColor.GRAY + "工作执照请在 /gambler shop 购买，或输入 /gambler job hunter|lumberjack|miner|fisherman");
            return;
        }
        Map<String, String> m = Map.of("hunter", "demon_hunter", "lumberjack", "lumberjack",
            "miner", "miner", "fisherman", "fisher");
        Shop.Entry en = Shop.goods(m.getOrDefault(args[1].toLowerCase(Locale.US), ""));
        if (en == null) { p.sendMessage(TAG + ChatColor.RED + "未知工作执照"); return; }
        if (shop.buyGoods(p, en, Shop.PAGE_GOODS)) {
            p.sendMessage(TAG + ChatColor.GRAY + "四种工作天赋（亡命之徒 / 清场伐木 / 核心矿工 / 超级诱饵）可在 /gambler shop 单独购买");
        }
    }

    private void game(Player p, String[] args) {
        if (!p.hasPermission("gambler.admin")) { p.sendMessage(TAG + ChatColor.RED + "需要 OP 权限"); return; }
        String a = args.length > 1 ? args[1].toLowerCase(Locale.US) : "status";
        switch (a) {
            case "start" -> { gameOn = true; p.sendMessage(TAG + ChatColor.GREEN + "Gambler 玩法已开启"); }
            case "stop" -> { gameOn = false; p.sendMessage(TAG + ChatColor.YELLOW + "Gambler 玩法已暂停（钱包与工作证保留）"); }
            case "potion" -> { potionOn = !potionOn; p.sendMessage(TAG + ChatColor.AQUA + "药水抽奖：" + (potionOn ? "开" : "关")); }
            default -> p.sendMessage(TAG + ChatColor.AQUA + "状态：" + (gameOn ? "运行中" : "已暂停") +
                " ｜ 钱包 " + fmt(wallet) + " ｜ 药水抽奖 " + (potionOn ? "开" : "关"));
        }
        save();
    }

    private void top(Player p) {
        List<Map.Entry<UUID, Stats>> list = new ArrayList<>(stats.entrySet());
        list.sort((a, b) -> Double.compare(b.getValue().net(), a.getValue().net()));
        p.sendMessage(ChatColor.AQUA + "════ 个人净收益排行 ════");
        int i = 0;
        for (Map.Entry<UUID, Stats> e : list) {
            if (++i > 8) break;
            String name = Bukkit.getOfflinePlayer(e.getKey()).getName();
            p.sendMessage(ChatColor.YELLOW + "#" + i + " " + ChatColor.WHITE + name +
                ChatColor.GRAY + " 净 " + ChatColor.GREEN + fmt(e.getValue().net()) +
                ChatColor.GRAY + "（赚 " + fmt(e.getValue().earned) + " / 花 " + fmt(e.getValue().spent) + "）");
        }
        p.sendMessage(ChatColor.GRAY + "团队共享钱包：" + fmt(wallet) + " Sitcoins");
    }
}
