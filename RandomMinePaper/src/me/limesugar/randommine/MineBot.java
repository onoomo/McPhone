package me.limesugar.randommine;

import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.Chest;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;

import java.util.*;

/**
 * 矿场机器人（1-8 级，可升级）：
 * 积分商店可买，放到 1-6 档矿场区域内后自动在所属矿场范围内挖矿，
 * 挖到的矿物直接存进所属矿场入口内的产出箱，右键机器人升级 / 收回。
 */
public class MineBot implements Listener {

    public static final Material BOT_BLOCK = Material.CARVED_PUMPKIN;
    public static final int MAX_LEVEL = 8;
    /** 1-8 级购买总价（升级差价 = 目标级价 - 当前级价） */
    public static final double[] PRICE = {80, 160, 280, 450, 700, 1050, 1500, 2200};
    /** 工作间隔（秒） */
    public static final int[] INTERVAL = {4, 3, 3, 2, 2, 2, 1, 1};
    /** 每轮最多挖几格 */
    public static final int[] PER_WORK = {1, 1, 2, 2, 3, 4, 5, 6};
    /** 搜寻半径 */
    public static final int[] RADIUS = {2, 3, 3, 4, 4, 5, 6, 7};

    /** 1 级可挖：石头类 + 煤/铜/铁；更高等级逐步解锁更稀有矿物 */
    public static final Set<Material> STONES = Collections.unmodifiableSet(new LinkedHashSet<>(Arrays.asList(
            Material.STONE, Material.DEEPSLATE, Material.COBBLESTONE, Material.ANDESITE,
            Material.DIORITE, Material.GRANITE, Material.TUFF, Material.CALCITE)));
    private static final Material[][] TIERS = {
            { Material.COAL_ORE, Material.DEEPSLATE_COAL_ORE, Material.COPPER_ORE, Material.DEEPSLATE_COPPER_ORE,
              Material.IRON_ORE, Material.DEEPSLATE_IRON_ORE },
            { Material.REDSTONE_ORE, Material.DEEPSLATE_REDSTONE_ORE, Material.LAPIS_ORE, Material.DEEPSLATE_LAPIS_ORE,
              Material.GOLD_ORE, Material.DEEPSLATE_GOLD_ORE, Material.NETHER_QUARTZ_ORE,
              Material.NETHER_GOLD_ORE, Material.GLOWSTONE },
            { Material.OBSIDIAN, Material.AMETHYST_BLOCK, Material.BUDDING_AMETHYST, Material.CRYING_OBSIDIAN },
            { Material.DIAMOND_ORE, Material.DEEPSLATE_DIAMOND_ORE, Material.EMERALD_ORE, Material.DEEPSLATE_EMERALD_ORE },
            { Material.COPPER_BLOCK, Material.IRON_BLOCK, Material.GOLD_BLOCK },
            { Material.ANCIENT_DEBRIS },
            { Material.DIAMOND_BLOCK, Material.EMERALD_BLOCK }
    };
    public static final String[] TIER_TEXT = {
            "石头 / 煤 / 铜 / 铁",
            "+ 红石 / 青金石 / 金 / 石英 / 荧石",
            "+ 黑曜石 / 紫水晶 / 哭泣黑曜石",
            "+ 钻石矿 / 绿宝石矿",
            "+ 铜块 / 铁块 / 金块",
            "+ 远古残骸",
            "+ 钻石块 / 绿宝石块（全部矿物）"
    };
    private static final Map<Material, Integer> TIER_OF = new HashMap<>();
    static {
        for (int t = 0; t < TIERS.length; t++) {
            for (Material m : TIERS[t]) TIER_OF.put(m, t + 1);
        }
    }

    /** 等级限制：1 级只能挖石头与煤铜铁，高级别才解锁稀有矿 */
    public static boolean canDig(int level, Material type) {
        if (STONES.contains(type)) return true;
        Integer tier = TIER_OF.get(type);
        return tier != null && tier <= level;
    }

    public static String tierText(int level) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < Math.min(level, TIER_TEXT.length); i++) {
            if (sb.length() > 0) sb.append(" / ");
            sb.append(TIER_TEXT[i]);
        }
        return sb.toString();
    }

    public final RandomMinePaper plugin;
    public final NamespacedKey BOT_KEY, LEVEL_KEY, PENDING_KEY, MINED_KEY;
    public final Map<String, BotRecord> bots = new LinkedHashMap<>();
    private final Random rnd = new Random();
    private long lastSave = System.currentTimeMillis();

    public static class BotRecord {
        public final String world;
        public final int x, y, z;
        public int level, mineId, mined;
        public double pending;
        public String owner;
        public long nextWork;
        public BotRecord(String world, int x, int y, int z, int level, int mineId,
                         String owner, double pending, int mined) {
            this.world = world; this.x = x; this.y = y; this.z = z;
            this.level = level; this.mineId = mineId; this.owner = owner;
            this.pending = pending; this.mined = mined;
        }
        public String key() { return world + ":" + x + "," + y + "," + z; }
        public Location location() { World w = Bukkit.getWorld(world); return w == null ? null : new Location(w, x, y, z); }
    }

    /** 机器人菜单 Holder */
    public static class BotHolder implements InventoryHolder {
        public final String page;      // shop / panel / hand
        public final int mineId;
        public final BotRecord bot;
        public BotHolder(String page, int mineId, BotRecord bot) {
            this.page = page; this.mineId = mineId; this.bot = bot;
        }
        @Override public Inventory getInventory() { return null; }
    }

    public MineBot(RandomMinePaper plugin) {
        this.plugin = plugin;
        BOT_KEY = new NamespacedKey(plugin, "mine_bot");
        LEVEL_KEY = new NamespacedKey(plugin, "mine_bot_level");
        PENDING_KEY = new NamespacedKey(plugin, "mine_bot_pending");
        MINED_KEY = new NamespacedKey(plugin, "mine_bot_mined");
    }

    public static String keyOf(Block b) {
        return b.getWorld().getName() + ":" + b.getX() + "," + b.getY() + "," + b.getZ();
    }

    /** 保持机器人所在区块常驻加载，否则无人时区块很快卸载导致机器人停工 */
    private void keepChunk(BotRecord r) {
        World w = Bukkit.getWorld(r.world);
        if (w != null) w.addPluginChunkTicket(r.x >> 4, r.z >> 4, plugin);
    }

    private void releaseChunk(BotRecord r) {
        World w = Bukkit.getWorld(r.world);
        if (w != null) w.removePluginChunkTicket(r.x >> 4, r.z >> 4, plugin);
    }

    public static double priceOf(int level) {
        return PRICE[Math.max(0, Math.min(MAX_LEVEL - 1, level - 1))];
    }

    /** 生成机器人物品（带 PDC 等级与「可带出」标记） */
    public ItemStack botItem(int level) {
        int lv = Math.max(1, Math.min(MAX_LEVEL, level));
        ItemStack it = new ItemStack(BOT_BLOCK);
        ItemMeta meta = it.getItemMeta();
        if (meta != null) {
            meta.setDisplayName(ChatColor.GOLD + "✦ 矿场机器人 Lv." + lv);
            List<String> lore = new ArrayList<>();
            lore.add(ChatColor.WHITE + "放在 1-6 档矿场区域内自动挖矿");
            lore.add(ChatColor.AQUA + "等级: " + lv + " / 8");
            lore.add(ChatColor.GRAY + "可挖矿物: " + tierText(lv));
            lore.add(ChatColor.GRAY + "间隔 " + INTERVAL[lv - 1] + "s · 每轮 " + PER_WORK[lv - 1]
                    + " 格 · 半径 " + RADIUS[lv - 1] + " 格");
            lore.add(ChatColor.YELLOW + "挖到的矿物放进该档矿场入口内的箱子");
            lore.add(ChatColor.YELLOW + "右键已放下的机器人: 升级 / 收回");
            meta.setLore(lore);
            PersistentDataContainer pdc = meta.getPersistentDataContainer();
            pdc.set(BOT_KEY, PersistentDataType.BYTE, (byte) 1);
            pdc.set(LEVEL_KEY, PersistentDataType.INTEGER, lv);
            pdc.set(PENDING_KEY, PersistentDataType.DOUBLE, 0.0);
            pdc.set(MINED_KEY, PersistentDataType.INTEGER, 0);
            it.setItemMeta(meta);
        }
        return plugin.shop.markShopItem(it);
    }

    public int levelOf(ItemStack it) {
        if (it == null || it.getType() != BOT_BLOCK) return 0;
        ItemMeta meta = it.getItemMeta();
        if (meta == null) return 0;
        PersistentDataContainer pdc = meta.getPersistentDataContainer();
        if (!Byte.valueOf((byte) 1).equals(pdc.get(BOT_KEY, PersistentDataType.BYTE))) return 0;
        Integer lv = pdc.get(LEVEL_KEY, PersistentDataType.INTEGER);
        return lv == null ? 1 : Math.max(1, Math.min(MAX_LEVEL, lv));
    }

    /** 通过坐标注册表识别已放置的机器人（方块 PDC 在 Paper 26.4 不可用） */
    public BotRecord recordAt(Block b) {
        if (b == null || b.getType() != BOT_BLOCK) return null;
        return bots.get(keyOf(b));
    }

    // ==================== 持久化 ====================

    public void save(ConfigurationSection s) {
        if (s == null) return;
        for (BotRecord r : bots.values()) {
            ConfigurationSection e = s.createSection(r.key());
            e.set("world", r.world);
            e.set("pos", Arrays.asList(r.x, r.y, r.z));
            e.set("level", r.level);
            e.set("mine", r.mineId);
            e.set("owner", r.owner);
            e.set("pending", r.pending);
            e.set("mined", r.mined);
        }
    }

    public void load(ConfigurationSection s) {
        bots.clear();
        if (s == null) return;
        for (String k : s.getKeys(false)) {
            ConfigurationSection e = s.getConfigurationSection(k);
            if (e == null) continue;
            List<Integer> pos = e.getIntegerList("pos");
            if (pos.size() < 3) continue;
            World w = Bukkit.getWorld(e.getString("world", ""));
            if (w == null) continue;
            Block b = w.getBlockAt(pos.get(0), pos.get(1), pos.get(2));
            if (b.getType() != BOT_BLOCK) continue; // 方块不在了就清理记录
            BotRecord r = new BotRecord(w.getName(), pos.get(0), pos.get(1), pos.get(2),
                    Math.max(1, Math.min(MAX_LEVEL, e.getInt("level", 1))),
                    e.getInt("mine", 1), e.getString("owner", ""),
                    e.getDouble("pending", 0), e.getInt("mined", 0));
            bots.put(r.key(), r);
            keepChunk(r);
        }
    }

    // ==================== 放置 / 交互 / 破坏 ====================

    @EventHandler
    public void onPlace(BlockPlaceEvent e) {
        int lv = levelOf(e.getItemInHand());
        if (lv <= 0) return;
        Block b = e.getBlock();
        Location l = b.getLocation();
        Player p = e.getPlayer();
        Mine m = plugin.mineAt(l);
        if (m == null) {
            e.setCancelled(true);
            p.sendMessage(plugin.TAG + ChatColor.RED + "机器人矿场外禁止放，请放在 1-6 档矿场区域内");
            return;
        }
        ItemMeta meta = e.getItemInHand().getItemMeta();
        double carryPending = 0;
        int carryMined = 0;
        if (meta != null) {
            Double carry = meta.getPersistentDataContainer().get(PENDING_KEY, PersistentDataType.DOUBLE);
            Integer mn = meta.getPersistentDataContainer().get(MINED_KEY, PersistentDataType.INTEGER);
            if (carry != null) carryPending = carry;
            if (mn != null) carryMined = mn;
        }
        BotRecord r = new BotRecord(b.getWorld().getName(), b.getX(), b.getY(), b.getZ(),
                lv, m.id, e.getPlayer().getUniqueId().toString(), carryPending, carryMined);
        bots.put(r.key(), r);
        keepChunk(r);
        plugin.persistConfig();
        e.getPlayer().sendMessage(plugin.TAG + ChatColor.GREEN + "[" + m.id + "档] 已放置矿场机器人 Lv." + lv
                + ChatColor.GRAY + "（只在本档矿场范围内挖矿，右键领取/升级/收回）");
    }

    @EventHandler
    public void onBreak(BlockBreakEvent e) {
        if (recordAt(e.getBlock()) == null) return;
        e.setCancelled(true);
        e.getPlayer().sendMessage(plugin.TAG + ChatColor.YELLOW + "机器人不可直接破坏，请右键机器人点「收回机器人」");
    }

    @EventHandler
    public void onInteract(PlayerInteractEvent e) {
        if (e.getAction() != Action.RIGHT_CLICK_BLOCK) return;
        Block b = e.getClickedBlock();
        BotRecord r = recordAt(b);
        if (r == null) return;
        if (plugin.hasSelection(e.getPlayer())) return;
        if (plugin.isAdmin(e.getPlayer()) && e.getItem() != null && e.getItem().getType() == plugin.adminTool) return;
        e.setCancelled(true);
        openPanel(e.getPlayer(), r);
    }

    // ==================== 自动挖矿 ====================

    /** 矿场重置前：把该档所有机器人收回，作为机器人物品放回该档入口产出箱，避免被新矿体覆盖丢失 */
    public int recallToChest(Mine m, String reason) {
        if (m == null) return 0;
        World w = Bukkit.getWorld(m.world);
        if (w == null) return 0;
        Location chestLoc = plugin.shop.botChestPos(m);
        if (chestLoc == null) return 0;
        Block chestBlock = w.getBlockAt(chestLoc);
        Inventory chestInv = (chestBlock.getState() instanceof Chest c) ? c.getInventory() : null;
        int done = 0;
        for (BotRecord r : new ArrayList<>(bots.values())) {
            if (r.mineId != m.id || !m.world.equals(r.world)) continue;
            Block self = w.getBlockAt(r.x, r.y, r.z);
            if (self.getType() == BOT_BLOCK) self.setType(Material.AIR, false);
            ItemStack back = botItem(r.level);
            ItemMeta meta = back.getItemMeta();
            if (meta != null) {
                meta.getPersistentDataContainer().set(PENDING_KEY, PersistentDataType.DOUBLE, r.pending);
                meta.getPersistentDataContainer().set(MINED_KEY, PersistentDataType.INTEGER, r.mined);
                back.setItemMeta(meta);
            }
            plugin.shop.markShopItem(back);
            if (chestInv != null && chestInv.firstEmpty() >= 0) chestInv.addItem(back);
            else w.dropItem(chestLoc.clone().add(0.5, 1.2, 0.5), back);
            releaseChunk(r);
            bots.remove(r.key());
            done++;
            try {
                Player owner = Bukkit.getPlayer(UUID.fromString(r.owner));
                if (owner != null) owner.sendMessage(plugin.TAG + ChatColor.YELLOW + "[" + m.id + "档] 矿场重置（"
                        + reason + "），你的机器人 Lv." + r.level + " 已收回至入口产出箱");
            } catch (Exception ignored) {}
        }
        if (done > 0) {
            plugin.persistConfig();
            plugin.getLogger().info("[" + m.id + "档] 矿场重置，已收回 " + done + " 台机器人至产出箱");
        }
        return done;
    }

    /** 由主插件每秒调用一次 */
    public void tick() {
        long now = System.currentTimeMillis();
        for (BotRecord r : new ArrayList<>(bots.values())) {
            if (now < r.nextWork) continue;
            World w = Bukkit.getWorld(r.world);
            if (w == null) continue;
            if (!w.isChunkLoaded(r.x >> 4, r.z >> 4)) keepChunk(r);
            if (!w.isChunkLoaded(r.x >> 4, r.z >> 4)) continue;
            Block self = w.getBlockAt(r.x, r.y, r.z);
            if (recordAt(self) != r) { bots.remove(r.key()); continue; }
            Mine m = plugin.mines.get(r.mineId);
            if (m == null || !m.world.equals(r.world)
                    || !m.contains(new Location(w, r.x, r.y, r.z))) {
                // 机器人不得存在于所属矿场范围之外
                bots.remove(r.key());
                continue;
            }
            r.nextWork = now + INTERVAL[r.level - 1] * 1000L;
            work(r, w, m);
        }
    }

    private void work(BotRecord r, World w, Mine m) {
        int rad = RADIUS[r.level - 1];
        int want = PER_WORK[r.level - 1];
        int yTop = Math.min(m.maxY, r.y + rad);
        int yBot = Math.max(m.minY, r.y - rad);
        if (yTop < yBot) return;
        int x0 = Math.max(m.minX, r.x - rad), x1 = Math.min(m.maxX, r.x + rad);
        int z0 = Math.max(m.minZ, r.z - rad), z1 = Math.min(m.maxZ, r.z + rad);
        int spanX = x1 - x0 + 1, spanY = yTop - yBot + 1, spanZ = z1 - z0 + 1;
        if (spanX <= 0 || spanY <= 0 || spanZ <= 0) return;

        // 机器人挖到的矿物放进所属矿场入口内的产出箱
        Location chestLoc = plugin.shop.botChestPos(m);
        Block chestBlock = chestLoc == null ? null : w.getBlockAt(chestLoc);
        Inventory chestInv = (chestBlock != null && chestBlock.getState() instanceof Chest c)
                ? c.getInventory() : null;
        if (chestInv == null) return;

        int dug = 0;
        Set<Long> tried = new HashSet<>();
        int maxTry = Math.min(600, want * 40);
        for (int t = 0; t < maxTry && dug < want; t++) {
            if (chestInv.firstEmpty() < 0) break; // 箱子满了就停工，等玩家取走矿物，绝不凭空吞掉产出
            int x = x0 + rnd.nextInt(spanX);
            int y = yBot + rnd.nextInt(spanY);
            int z = z0 + rnd.nextInt(spanZ);
            long k = ((long) (x - m.minX) << 20) | ((long) (y - m.minY) << 10) | (z - m.minZ);
            if (!tried.add(k)) continue;
            Block b = w.getBlockAt(x, y, z);
            Material type = b.getType();
            if (!Mine.ALL_ORES.contains(type) && !STONES.contains(type)) continue;
            if (!canDig(r.level, type)) continue; // 等级不够的矿物跳过
            if (plugin.shop.kindAt(b.getLocation()) != null || plugin.shop.isBotChest(b.getLocation())) continue;
            b.setType(Material.AIR, false);
            if (!STONES.contains(type)) {
                // 存实际矿物掉落物（与讲台收购清单一致），石头/深板岩不占箱子
                Material mineral = Mine.toMineral(type);
                chestInv.addItem(new ItemStack(mineral != null ? mineral : type, 1));
            }
            r.mined++;
            dug++;
        }
        if (dug > 0 && System.currentTimeMillis() - lastSave > 30_000L) {
            lastSave = System.currentTimeMillis();
            plugin.persistConfig(); // 每 30 秒落盘，避免崩服丢失机器人产出
        }
    }

    // ==================== 菜单 ====================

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

    private void border(Inventory inv) {
        ItemStack glass = item(Material.LIGHT_BLUE_STAINED_GLASS_PANE, " ");
        for (int i = 0; i < inv.getSize(); i++) {
            int row = i / 9, col = i % 9;
            if (row == 0 || row == 5 || col == 0 || col == 8) inv.setItem(i, glass);
        }
    }

    private String fmt(double v) {
        return v == (long) v ? String.valueOf((long) v) : String.format(Locale.US, "%.1f", v);
    }

    /** 机器人商店：1-8 级购买 / 手持升级 */
    public void openShop(Player p, Mine m) {
        Inventory inv = Bukkit.createInventory(new BotHolder("shop", m.id, null), 54,
                ChatColor.GOLD + "[" + m.id + "档] 矿场机器人 · 1-8 级");
        border(inv);
        inv.setItem(4, item(BOT_BLOCK, ChatColor.GREEN + "矿场机器人商店",
                ChatColor.AQUA + "当前积分: " + fmt(plugin.shop.balance(p)),
                ChatColor.GRAY + "购买后放到本档矿场区域内，自动在矿场范围内挖矿",
                ChatColor.GRAY + "挖到的矿物直接存进该档入口内的箱子，右键机器人升级 / 收回",
                ChatColor.YELLOW + "箱子满时机器人暂停，打开箱子取走矿物即可继续"));
        int lv = levelOf(p.getInventory().getItemInMainHand());
        for (int i = 0; i < MAX_LEVEL; i++) {
            int level = i + 1;
            double price = PRICE[i];
            inv.setItem(10 + i, item(BOT_BLOCK, ChatColor.GOLD + "✦ 矿场机器人 Lv." + level,
                    ChatColor.GRAY + "购买价: " + ChatColor.GOLD + fmt(price) + " 积分",
                    ChatColor.GREEN + "可挖: " + tierText(level),
                    ChatColor.AQUA + "间隔 " + INTERVAL[i] + "s · 每轮 " + PER_WORK[i]
                            + " 格 · 半径 " + RADIUS[i] + " 格",
                    (plugin.shop.balance(p) >= price ? ChatColor.GREEN + "● 积分足够" : ChatColor.RED + "○ 积分不足"),
                    (lv > 0 ? ChatColor.YELLOW + "也可手持 Lv." + lv + " 机器人点下方升级" : ChatColor.YELLOW + "点击购买")));
        }
        inv.setItem(45, item(Material.ARROW, ChatColor.WHITE + "返回积分换物品商店"));
        inv.setItem(46, item(Material.ANVIL, ChatColor.GOLD + "手持机器人升级",
                ChatColor.GRAY + (lv > 0 ? "当前手持: Lv." + lv + (lv >= MAX_LEVEL ? "（已满级）" : " → Lv." + (lv + 1)) : "请手持机器人"),
                ChatColor.YELLOW + "点击扣差价升级"));
        inv.setItem(47, item(Material.CHEST, ChatColor.AQUA + "我的机器人",
                ChatColor.GRAY + "机器人坐标 / 等级 / 待领取积分",
                ChatColor.YELLOW + "/rmine bots"));
        p.openInventory(inv);
    }

    public void openPanel(Player p, BotRecord r) {
        Inventory inv = Bukkit.createInventory(new BotHolder("panel", r.mineId, r), 54,
                ChatColor.GOLD + "✦ 矿场机器人 Lv." + r.level + " · " + r.mineId + "档");
        border(inv);
        inv.setItem(4, item(BOT_BLOCK, ChatColor.GOLD + "矿场机器人 Lv." + r.level,
                ChatColor.AQUA + "所属矿场: " + r.mineId + "档 " + plugin.mines.get(r.mineId).name,
                ChatColor.GRAY + "坐标: " + r.world + " " + r.x + "," + r.y + "," + r.z,
                ChatColor.GREEN + "可挖: " + tierText(r.level),
                ChatColor.GRAY + "间隔 " + INTERVAL[r.level - 1] + "s · 每轮 " + PER_WORK[r.level - 1]
                        + " 格 · 半径 " + RADIUS[r.level - 1] + " 格"));
        inv.setItem(20, item(Material.DIAMOND_ORE, ChatColor.AQUA + "累计挖矿 " + r.mined + " 格",
                ChatColor.GRAY + "只挖所属矿场范围内的矿物",
                ChatColor.YELLOW + "挖到的矿物自动存进该档入口内的箱子"));
        inv.setItem(22, r.pending > 0
                ? item(Material.EMERALD, ChatColor.GREEN + "领取旧存档 " + fmt(r.pending) + " 积分",
                        ChatColor.GRAY + "新产出已改为直接进箱子，这是旧版结余")
                : item(Material.CHEST, ChatColor.GOLD + "产出在矿场箱子中",
                        ChatColor.GRAY + "入口正内侧第一格的箱子，打开取走矿物",
                        ChatColor.GRAY + "箱子满时机器人暂停，取走后继续挖"));
        if (r.level < MAX_LEVEL) {
            double cost = PRICE[r.level] - PRICE[r.level - 1];
            inv.setItem(24, item(Material.GOLD_BLOCK, ChatColor.GOLD + "升级到 Lv." + (r.level + 1),
                    ChatColor.GRAY + "差价: " + fmt(cost) + " 积分",
                    ChatColor.GREEN + "解锁: " + TIER_TEXT[r.level - 1],
                    ChatColor.AQUA + "间隔 " + INTERVAL[r.level] + "s · 每轮 " + PER_WORK[r.level]
                            + " 格 · 半径 " + RADIUS[r.level] + " 格",
                    ChatColor.YELLOW + "点击升级"));
        } else {
            inv.setItem(24, item(Material.NETHER_STAR, ChatColor.GOLD + "已满级 Lv.8",
                    ChatColor.GRAY + "最高等级，无需继续升级"));
        }
        inv.setItem(26, item(Material.CHEST, ChatColor.YELLOW + "收回机器人",
                ChatColor.GRAY + "退回机器人物品到背包（保留等级与可带出标记）"));
        inv.setItem(45, item(Material.ARROW, ChatColor.WHITE + "关闭"));
        p.openInventory(inv);
    }

    @EventHandler
    public void onClick(InventoryClickEvent e) {
        if (!(e.getWhoClicked() instanceof Player)) return;
        if (!(e.getView().getTopInventory().getHolder() instanceof BotHolder)) return;
        e.setCancelled(true);
        Player p = (Player) e.getWhoClicked();
        BotHolder h = (BotHolder) e.getView().getTopInventory().getHolder();
        int slot = e.getRawSlot();
        if (slot >= 54 || e.getCurrentItem() == null) return;

        if (h.page.equals("shop")) {
            Mine m = plugin.mines.get(h.mineId);
            if (slot == 45) { if (m != null) plugin.shop.openBuild(p, m); return; }
            if (slot == 46) { upgradeHeld(p); return; }
            if (slot == 47) { listMine(p); return; }
            if (slot >= 10 && slot <= 17) {
                int level = slot - 9;
                double price = priceOf(level);
                if (!plugin.shop.spendPoints(p, price)) return;
                p.getInventory().addItem(botItem(level));
                p.sendMessage(plugin.TAG + ChatColor.GREEN + "购买成功：矿场机器人 Lv." + level
                        + ChatColor.GRAY + "（消耗 " + fmt(price) + " 积分，放到矿场区域内自动挖矿）");
                openShop(p, m);
            }
            return;
        }

        if (h.page.equals("panel")) {
            BotRecord r = h.bot;
            Block b = r == null ? null : r.location() == null ? null : r.location().getBlock();
            if (slot == 45) { p.closeInventory(); return; }
            if (recordAt(b) != r) { p.sendMessage(plugin.TAG + ChatColor.RED + "机器人已不存在"); p.closeInventory(); return; }
            if (slot == 22) {
                if (r.pending <= 0) {
                    p.sendMessage(plugin.TAG + ChatColor.YELLOW + "机器人挖到的矿物已存进该档矿场入口内的箱子，请打开箱子取走");
                    return;
                }
                double amount = r.pending;
                r.pending = 0;
                plugin.shop.addPoints(p, amount, "矿场机器人挖矿");
                plugin.persistConfig();
                p.sendMessage(plugin.TAG + ChatColor.GREEN + "已领取机器人挖矿积分: " + fmt(amount));
                openPanel(p, r);
                return;
            }
            if (slot == 24) {
                if (r.level >= MAX_LEVEL) return;
                double cost = PRICE[r.level] - PRICE[r.level - 1];
                if (!plugin.shop.spendPoints(p, cost)) return;
                r.level++;
                plugin.persistConfig();
                p.sendMessage(plugin.TAG + ChatColor.GREEN + "机器人已升级到 Lv." + r.level
                        + ChatColor.GRAY + "（消耗 " + fmt(cost) + " 积分）");
                openPanel(p, r);
                return;
            }
            if (slot == 26) {
                ItemStack back = botItem(r.level);
                ItemMeta meta = back.getItemMeta();
                if (meta != null) {
                    meta.getPersistentDataContainer().set(PENDING_KEY, PersistentDataType.DOUBLE, r.pending);
                    meta.getPersistentDataContainer().set(MINED_KEY, PersistentDataType.INTEGER, r.mined);
                    back.setItemMeta(meta);
                }
                plugin.shop.markShopItem(back);
                b.setType(Material.AIR, false);
                releaseChunk(r);
                bots.remove(r.key());
                p.getInventory().addItem(back);
                plugin.persistConfig();
                p.sendMessage(plugin.TAG + ChatColor.GREEN + "已收回机器人 Lv." + r.level
                        + (r.pending > 0 ? ChatColor.YELLOW + "（未领取的 " + fmt(r.pending) + " 积分仍保留在机器人物品中，请重新放置后领取）" : ""));
                p.closeInventory();
            }
        }
    }

    /** 手持机器人升级（扣差价） */
    private void upgradeHeld(Player p) {
        ItemStack it = p.getInventory().getItemInMainHand();
        int lv = levelOf(it);
        if (lv <= 0) { p.sendMessage(plugin.TAG + ChatColor.YELLOW + "请手持矿场机器人再点升级"); return; }
        if (lv >= MAX_LEVEL) { p.sendMessage(plugin.TAG + ChatColor.YELLOW + "机器人已是最高 Lv.8"); return; }
        double cost = PRICE[lv] - PRICE[lv - 1];
        if (!plugin.shop.spendPoints(p, cost)) return;
        ItemStack up = botItem(lv + 1);
        ItemMeta oldMeta = it.getItemMeta();
        if (oldMeta != null) {
            PersistentDataContainer old = oldMeta.getPersistentDataContainer();
            Double pending = old.get(PENDING_KEY, PersistentDataType.DOUBLE);
            Integer mined = old.get(MINED_KEY, PersistentDataType.INTEGER);
            ItemMeta newMeta = up.getItemMeta();
            if (newMeta != null) {
                if (pending != null) newMeta.getPersistentDataContainer().set(PENDING_KEY, PersistentDataType.DOUBLE, pending);
                if (mined != null) newMeta.getPersistentDataContainer().set(MINED_KEY, PersistentDataType.INTEGER, mined);
                up.setItemMeta(newMeta);
            }
        }
        it.setAmount(0);
        p.getInventory().addItem(up);
        p.sendMessage(plugin.TAG + ChatColor.GREEN + "手持机器人已升级到 Lv." + (lv + 1)
                + ChatColor.GRAY + "（消耗 " + fmt(cost) + " 积分）");
    }

    /** /rmine bots 列出自己的机器人 */
    public void listMine(Player p) {
        List<BotRecord> own = new ArrayList<>();
        for (BotRecord r : bots.values()) {
            if (r.owner.equals(p.getUniqueId().toString())) own.add(r);
        }
        if (own.isEmpty()) {
            p.sendMessage(plugin.TAG + ChatColor.YELLOW + "你还没有放置机器人，可在矿场木桶商店买机器人");
            return;
        }
        p.sendMessage(plugin.TAG + ChatColor.AQUA + "===== 我的矿场机器人 (" + own.size() + ") =====");
        for (BotRecord r : own) {
            p.sendMessage(ChatColor.GRAY + "Lv." + ChatColor.GOLD + r.level
                    + ChatColor.GRAY + " | " + r.mineId + "档 | " + r.world + " " + r.x + "," + r.y + "," + r.z
                    + ChatColor.GREEN + " | 待领 " + fmt(r.pending) + " 积分"
                    + ChatColor.GRAY + " | 累计挖 " + r.mined + " 格");
        }
    }
}
