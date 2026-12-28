package me.limesugar.gambler;

import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.player.PlayerRespawnEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;

import java.util.*;

/**
 * 原版 Gambler（xdluck）商店与一次性付费解锁的服务端移植。
 * 商品结构、价格、前置依赖、置顶顺序与保险规则均对照原版 ShopSettings / UnlockKey；
 * 另把「幸运光环」作为商店最高价值商品加入。
 * 统一使用 54 格标准箱子菜单，Java 与 Geyser 基岩版均可直接点击购买。
 */
public class Shop implements Listener {

    public static final long AURA_PRICE = 500L;

    public enum Kind { LICENSE, PERK, INSURANCE, ITEM, AURA }

    public static class Entry {
        public final String id;
        public final String name;
        public final Kind kind;
        public final long price;
        public final Material icon;
        public final Material give;
        public final int count;
        public final String requires;
        public final String desc;
        public final boolean highValue;

        Entry(String id, String name, Kind kind, long price, Material icon,
              Material give, int count, String requires, String desc, boolean highValue) {
            this.id = id; this.name = name; this.kind = kind; this.price = price;
            this.icon = icon; this.give = give; this.count = count;
            this.requires = requires; this.desc = desc; this.highValue = highValue;
        }
    }

    /** 与原版 ShopSettings.defaults() + PINNED 一致的 10 项，另加幸运光环（高价值） */
    public static final List<Entry> GOODS = List.of(
        // PINNED 置顶两项
        e("insurance", "团队保险", Kind.INSURANCE, 400, Material.TOTEM_OF_UNDYING, null, 0,
            "团队共享 1 次保底；死亡时消耗并保留全部物品与经验，用完可再买"),
        e("ender_chest", "末影箱", Kind.ITEM, 500, Material.ENDER_CHEST, Material.ENDER_CHEST, 1,
            "直接发放 1 个末影箱（可重复购买）"),
        // 新增高价值商品
        e("lucky_aura", "✦ 幸运光环 ✦", Kind.AURA, AURA_PRICE, Material.CLOCK, null, 0,
            "右键激活：免疫全部伤害 + 半径 6 格敌对生物秒杀，持续 3 分钟"),
        // 四张工作执照（每人购买）
        e("demon_hunter", "猎魔执照", Kind.LICENSE, 600, Material.IRON_SWORD, null, 0,
            "击杀怪物可赚取 Sitcoins（需先持有本执照才能买「亡命之徒」）"),
        e("lumberjack", "伐木执照", Kind.LICENSE, 200, Material.IRON_AXE, null, 0,
            "砍伐原木可赚取 Sitcoins（需先持有本执照才能买「清场伐木」）"),
        e("miner", "矿工执照", Kind.LICENSE, 600, Material.IRON_PICKAXE, null, 0,
            "挖掘矿石可赚取 Sitcoins（需先持有本执照才能买「核心矿工」）"),
        e("fisher", "渔夫执照", Kind.LICENSE, 400, Material.FISHING_ROD, null, 0,
            "钓鱼可赚取 Sitcoins（需先持有本执照才能买「超级诱饵」）"),
        // 四种工作天赋（perk，需对应执照）
        e("outlaw", "【亡命之徒】", Kind.PERK, 1000, Material.SKELETON_SKULL, null, 0, "demon_hunter",
            "血量低于 2 颗心时杀怪收益 3×"),
        e("clear_cut", "【清场伐木】", Kind.PERK, 1000, Material.OAK_SAPLING, null, 0, "lumberjack",
            "连砍收益最高 50×，但 10 连后可能惊动 2 只熊"),
        e("core_miner", "【核心矿工】", Kind.PERK, 1000, Material.MAGMA_BLOCK, null, 0, "miner",
            "挖得越深收益越高，热量满格会着火"),
        e("super_bait", "【超级诱饵】", Kind.PERK, 1000, Material.COD, null, 0, "fisher",
            "连钓收益大幅提高，但可能钓上怪物")
    );

    private static Entry e(String id, String name, Kind kind, long price, Material icon,
                           Material give, int count, String desc) {
        return new Entry(id, name, kind, price, icon, give, count, null, desc, false);
    }

    private static Entry e(String id, String name, Kind kind, long price, Material icon,
                           Material give, int count, String requires, String desc) {
        return new Entry(id, name, kind, price, icon, give, count, requires, desc, false);
    }

    public static final class Unlock {
        public final String id, name, desc;
        public final long price;
        public final Material icon;

        Unlock(String id, String name, long price, Material icon, String desc) {
            this.id = id; this.name = name; this.price = price; this.icon = icon; this.desc = desc;
        }
    }

    /** 与原版 UnlockKey 的 17 项及默认价格一致，团队共享一次性解锁 */
    public static final List<Unlock> UNLOCKS = List.of(
        new Unlock("CHOP_TREE", "砍树许可", 50, Material.OAK_LOG, "解锁砍伐原木"),
        new Unlock("MINE", "采矿许可", 150, Material.STONE_PICKAXE, "解锁挖掘矿石"),
        new Unlock("CRAFTING_TABLE", "工作台", 100, Material.CRAFTING_TABLE, "解锁工作台与幸运工作台"),
        new Unlock("FURNACE", "熔炉", 150, Material.FURNACE, "解锁熔炉 / 高炉 / 烟熏炉"),
        new Unlock("CONTAINER", "容器", 50, Material.CHEST, "解锁箱子 / 桶 / 潜影盒 / 末影箱"),
        new Unlock("ANVIL", "铁砧", 150, Material.ANVIL, "解锁铁砧与修剪"),
        new Unlock("ENCHANTING_TABLE", "附魔台", 150, Material.ENCHANTING_TABLE, "解锁附魔台"),
        new Unlock("BREWING_STAND", "酿造台", 150, Material.BREWING_STAND, "解锁酿造台"),
        new Unlock("SMITHING_TABLE", "锻造台", 150, Material.SMITHING_TABLE, "解锁锻造台"),
        new Unlock("STONECUTTER", "切石机", 100, Material.STONECUTTER, "解锁切石机"),
        new Unlock("GRINDSTONE", "砂轮", 100, Material.GRINDSTONE, "解锁砂轮"),
        new Unlock("LOOM", "织布机", 50, Material.LOOM, "解锁织布机"),
        new Unlock("CARTOGRAPHY_TABLE", "制图台", 50, Material.CARTOGRAPHY_TABLE, "解锁制图台"),
        new Unlock("ENTER_NETHER", "进入下界", 800, Material.NETHERRACK, "解锁下界传送门"),
        new Unlock("ENTER_END", "进入末地", 1500, Material.END_STONE, "解锁末地传送门"),
        new Unlock("BREAK_CRYSTAL", "破坏末影水晶", 300, Material.END_CRYSTAL, "解锁破坏末影水晶"),
        new Unlock("FIGHT_DRAGON", "挑战末影龙", 500, Material.DRAGON_HEAD, "解锁攻击末影龙")
    );

    /** 全部商品与解锁合并在 1 页（54 格箱子）；保留旧常量名以兼容命令与菜单调用 */
    public static final int PAGE_SHOP = 0, PAGE_GOODS = 0, PAGE_UNLOCKS = 0;
    public static final int PAGES = 1;
    private static final int SIZE = 54;

    /** 页面 -> 槽位 -> 商品 / 解锁项 */
    private final Map<Integer, Map<Integer, Entry>> goodSlots = new HashMap<>();
    private final Map<Integer, Map<Integer, Unlock>> unlockSlots = new HashMap<>();
    private final Map<Inventory, Integer> views = new HashMap<>();

    private final GamblerPaper g;

    public Shop(GamblerPaper plugin) { this.g = plugin; buildLayout(); }

    private void buildLayout() {
        // 单页布局：上两行 11 项商品（4 执照 + 4 天赋 + 保险 / 末影箱 / 幸运光环居中），
        // 下两行 17 项全队一次性解锁；行首第 9 / 27 格为分区标牌
        Map<Integer, Entry> goods = new LinkedHashMap<>();
        int[] gSlots = {10, 11, 12, 13, 14, 15, 16, 17, 19, 21, 22};
        for (int k = 0; k < GOODS.size(); k++) goods.put(gSlots[k], GOODS.get(k));
        goodSlots.put(PAGE_SHOP, goods);

        Map<Integer, Unlock> unlocks = new LinkedHashMap<>();
        int[] uSlots = {28, 29, 30, 31, 32, 33, 34, 35, 36, 37, 38, 39, 40, 41, 42, 43, 44};
        for (int k = 0; k < UNLOCKS.size(); k++) unlocks.put(uSlots[k], UNLOCKS.get(k));
        unlockSlots.put(PAGE_SHOP, unlocks);
    }

    public void open(Player p, int page) {
        if (!g.requireWorld(p)) return;
        if (!g.gameOn) { p.sendMessage(GamblerPaper.TAG + ChatColor.YELLOW + "玩法已暂停"); return; }
        page = PAGE_SHOP;
        Inventory inv = Bukkit.createInventory(null, SIZE,
            ChatColor.AQUA + "" + ChatColor.BOLD + "✦ Gambler 商店 · 商品 / 天赋 / 功能解锁");
        views.put(inv, page);
        ItemStack filler = plain(Material.GRAY_STAINED_GLASS_PANE, " ");
        for (int s = 0; s < SIZE; s++) inv.setItem(s, filler);

        // 分区标牌
        inv.setItem(9, plain(Material.LIGHT_BLUE_STAINED_GLASS_PANE,
            ChatColor.AQUA + "" + ChatColor.BOLD + "🛒 商品区 · 执照 / 天赋 / 珍稀道具"));
        inv.setItem(27, plain(Material.LIGHT_BLUE_STAINED_GLASS_PANE,
            ChatColor.AQUA + "" + ChatColor.BOLD + "🔓 功能解锁区 · 全队共享"));

        for (Map.Entry<Integer, Entry> en : goodSlots.get(page).entrySet())
            inv.setItem(en.getKey(), display(en.getValue(), p));
        for (Map.Entry<Integer, Unlock> en : unlockSlots.get(page).entrySet())
            inv.setItem(en.getKey(), displayUnlock(en.getValue(), p));

        // 底栏：钱包与保险信息
        inv.setItem(45, plain(Material.BOOK,
            ChatColor.GRAY + "点击物品购买，均从团队共享钱包扣款"));
        inv.setItem(49, plain(Material.GOLD_INGOT,
            ChatColor.GOLD + "团队钱包：" + ChatColor.GREEN + GamblerPaper.fmt(g.wallet) + " Sitcoins",
            ChatColor.GRAY + "保险：" + g.insurance + " 次 ｜ " + ChatColor.LIGHT_PURPLE +
                "幸运光环 " + GamblerPaper.fmt(Shop.AURA_PRICE) + " 币"));
        inv.setItem(53, plain(Material.BOOK,
            ChatColor.GRAY + "解锁项一次购买，全队永久生效"));
        p.openInventory(inv);
    }

    private ItemStack display(Entry en, Player p) {
        ItemStack it = new ItemStack(en.icon);
        ItemMeta m = it.getItemMeta();
        m.setDisplayName((en.highValue ? ChatColor.LIGHT_PURPLE : ChatColor.GOLD) + en.name);
        boolean affordable = g.wallet >= en.price;
        List<String> lore = new ArrayList<>();
        lore.add((affordable ? ChatColor.GREEN : ChatColor.RED) + "价格：" + GamblerPaper.fmt(en.price) + " Sitcoins");
        lore.add(ChatColor.GRAY + en.desc);
        if (en.requires != null) {
            String rn = goods(en.requires) == null ? en.requires : goods(en.requires).name;
            lore.add(g.owns(p.getUniqueId(), en.requires)
                ? ChatColor.GREEN + "✓ 已持有前置：" + rn
                : ChatColor.RED + "✗ 需要先购买：" + rn);
        }
        if (g.owns(p.getUniqueId(), en.id)) lore.add(ChatColor.GREEN + "✓ 已拥有（无需重复购买）");
        if (en.kind == Kind.INSURANCE && g.insurance > 0)
            lore.add(ChatColor.YELLOW + "当前保险生效中：" + g.insurance + " 次");
        if (en.highValue) {
            m.setEnchantmentGlintOverride(true);
            lore.add(ChatColor.LIGHT_PURPLE + "★ 稀有道具 · 右键激活 ★");
        }
        lore.add(ChatColor.AQUA + "点击购买");
        m.setLore(lore);
        it.setItemMeta(m);
        return it;
    }

    private ItemStack displayUnlock(Unlock u, Player p) {
        ItemStack it = new ItemStack(u.icon);
        ItemMeta m = it.getItemMeta();
        m.setDisplayName(ChatColor.GOLD + u.name);
        boolean unlocked = g.unlocks.contains(u.id);
        boolean affordable = g.wallet >= u.price;
        m.setLore(List.of(
            ChatColor.GRAY + u.desc,
            affordable ? ChatColor.GREEN + "价格：" + u.price + " Sitcoins" : ChatColor.RED + "价格：" + u.price + " Sitcoins",
            unlocked ? ChatColor.GREEN + "✓ 全队已解锁" : ChatColor.AQUA + "点击解锁（全队共享，一次付费）"
        ));
        if (unlocked) m.setEnchantmentGlintOverride(true);
        it.setItemMeta(m);
        return it;
    }

    private ItemStack plain(Material mat, String name, String... lore) {
        ItemStack it = new ItemStack(mat);
        ItemMeta m = it.getItemMeta();
        m.setDisplayName(name);
        if (lore.length > 0) m.setLore(Arrays.asList(lore));
        it.setItemMeta(m);
        return it;
    }

    @EventHandler
    public void onClick(InventoryClickEvent e) {
        if (!(e.getWhoClicked() instanceof Player p) || !g.inWorld(p)) return;
        Integer page = views.get(e.getView().getTopInventory());
        if (page == null) return;
        e.setCancelled(true);
        int slot = e.getRawSlot();
        if (slot >= SIZE) return;

        if (slot == 45 || slot == 49 || slot == 53) return;

        Entry en = goodSlots.getOrDefault(page, Collections.emptyMap()).get(slot);
        if (en != null) { buyGoods(p, en, page); return; }
        Unlock u = unlockSlots.getOrDefault(page, Collections.emptyMap()).get(slot);
        if (u != null) { buyUnlock(p, u, page); }
    }

    @EventHandler
    public void onClose(org.bukkit.event.inventory.InventoryCloseEvent e) {
        views.remove(e.getInventory());
    }

    public static Entry goods(String id) {
        for (Entry en : GOODS) if (en.id.equals(id)) return en;
        return null;
    }

    /** 与原版 Shop.buy 的顺序一致：已拥有 -> 前置 -> 保险已生效 -> 余额 -> 扣款发放 */
    public boolean buyGoods(Player p, Entry en, int page) {
        UUID id = p.getUniqueId();
        if ((en.kind == Kind.LICENSE || en.kind == Kind.PERK) && g.owns(id, en.id)) {
            p.sendMessage(GamblerPaper.TAG + ChatColor.GRAY + "你已经拥有「" + en.name + "」");
            return false;
        }
        if (en.requires != null && !g.owns(id, en.requires)) {
            Entry req = goods(en.requires);
            p.sendMessage(GamblerPaper.TAG + ChatColor.RED + "需要先购买「" +
                (req == null ? en.requires : req.name) + "」才能购买「" + en.name + "」");
            return false;
        }
        if (en.kind == Kind.INSURANCE && g.insurance > 0) {
            p.sendMessage(GamblerPaper.TAG + ChatColor.YELLOW + "团队保险已生效（剩余 " +
                g.insurance + " 次），用完后才能再次购买");
            return false;
        }
        if (!g.spend(p, en.price)) return false;

        switch (en.kind) {
            case LICENSE, PERK -> {
                g.owned.computeIfAbsent(id, k -> new HashSet<>()).add(en.id);
                // 兼容现有工作事件：执照映射到旧 jobs 键
                if (en.id.equals("demon_hunter")) g.grantJob(id, "hunter");
                if (en.id.equals("lumberjack")) g.grantJob(id, "lumberjack");
                if (en.id.equals("miner")) g.grantJob(id, "miner");
                if (en.id.equals("fisher")) g.grantJob(id, "fisherman");
            }
            case INSURANCE -> g.insurance++;
            case ITEM -> giveOrDrop(p, new ItemStack(en.give, en.count));
            case AURA -> giveOrDrop(p, g.auraItem());
        }
        g.save();
        p.playSound(p.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 0.6f, 1.4f);
        p.sendMessage(GamblerPaper.TAG + ChatColor.GREEN + "购买成功：「" + en.name + "」" +
            ChatColor.GRAY + "（-" + GamblerPaper.fmt(en.price) + " Sitcoins）");
        if (en.highValue) {
            String msg = GamblerPaper.TAG + ChatColor.LIGHT_PURPLE +
                p.getName() + " 购得「幸运光环」！右键激活：免疫伤害 + 6 格秒杀";
            for (Player online : Bukkit.getOnlinePlayers()) if (g.inWorld(online)) online.sendMessage(msg);
        }
        open(p, page);
        return true;
    }

    public boolean buyUnlock(Player p, Unlock u, int page) {
        if (g.unlocks.contains(u.id)) {
            p.sendMessage(GamblerPaper.TAG + ChatColor.GRAY + "「" + u.name + "」全队已解锁");
            return false;
        }
        if (!g.spend(p, u.price)) return false;
        g.unlocks.add(u.id);
        g.save();
        p.playSound(p.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 0.6f, 1.4f);
        p.sendMessage(GamblerPaper.TAG + ChatColor.GREEN + "全队已解锁「" + u.name + "」" +
            ChatColor.GRAY + "（-" + u.price + " Sitcoins）");
        open(p, page);
        return true;
    }

    private void giveOrDrop(Player p, ItemStack it) {
        if (p.getInventory().firstEmpty() >= 0) p.getInventory().addItem(it);
        else p.getWorld().dropItemNaturally(p.getLocation(), it);
    }

    /** 未解锁时的统一提示；与商店直接联动 */
    public boolean requireUnlock(Player p, String key) {
        if (!g.inWorld(p)) return true; // 主世界不拦截任何方块 / 维度 / 工作台
        if (g.unlocks.contains(key)) return true;
        Unlock u = null;
        for (Unlock x : UNLOCKS) if (x.id.equals(key)) { u = x; break; }
        if (u == null) return true;
        p.sendMessage(GamblerPaper.TAG + ChatColor.RED + "「" + u.name + "」尚未解锁（" +
            u.price + " 币，全队共享）" + ChatColor.AQUA + " → /gambler shop 打开商店解锁");
        return false;
    }

    /** 原版 Insurance：死亡时消耗 1 次团队保险，保留背包与经验并广播；每次死亡每人最多用 1 次 */
    @EventHandler
    public void onDeath(org.bukkit.event.entity.PlayerDeathEvent e) {
        if (!g.gameOn || g.insurance <= 0) return;
        Player p = e.getEntity();
        if (!g.inWorld(p)) return;
        if (g.insuredDeaths.contains(p.getUniqueId())) return;
        if (Bukkit.getWorlds().get(0).getGameRuleValue(org.bukkit.GameRule.KEEP_INVENTORY) == Boolean.TRUE) return;
        g.insurance--;
        g.insuredDeaths.add(p.getUniqueId());
        e.setKeepInventory(true);
        e.getDrops().clear();
        e.setKeepLevel(true);
        g.save();
        String msg = GamblerPaper.TAG + ChatColor.GOLD + "🛡 团队保险生效：" +
            p.getName() + " 保住了全部物品与经验（剩余 " + g.insurance + " 次）";
        for (Player online : Bukkit.getOnlinePlayers()) if (g.inWorld(online)) online.sendMessage(msg);
    }

    @EventHandler
    public void onRespawn(PlayerRespawnEvent e) {
        g.insuredDeaths.remove(e.getPlayer().getUniqueId());
    }
}
