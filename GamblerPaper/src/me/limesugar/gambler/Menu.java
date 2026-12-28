package me.limesugar.gambler;

import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;

import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;

/** 总入口菜单：进服自动发放可右键的「Gambler 菜单」物品，打开即玩法 / 商店 / 股票三大入口。 */
public class Menu implements Listener {
    private static final int SIZE = 27;
    private final GamblerPaper g;
    private final Map<Inventory, String> views = new HashMap<>();

    public Menu(GamblerPaper plugin) { this.g = plugin; }

    /** 进服发放的菜单物品标记 */
    public boolean isMenuItem(ItemStack it) {
        return it != null && it.hasItemMeta()
            && it.getItemMeta().getPersistentDataContainer().has(GamblerPaper.MENU_KEY, PersistentDataType.BYTE);
    }

    public ItemStack menuItem() {
        ItemStack it = new ItemStack(Material.CLOCK);
        ItemMeta m = it.getItemMeta();
        m.setDisplayName(ChatColor.AQUA + "" + ChatColor.BOLD + "✦ Gambler 菜单 ✦ " + ChatColor.GRAY + "(右键)");
        m.setLore(Arrays.asList(
            ChatColor.GRAY + "打开 玩法 / 商店 / 股票 入口",
            ChatColor.GREEN + "我的钱：" + ChatColor.WHITE + "0 Sitcoins" + ChatColor.DARK_GRAY + "（赚 0 / 花 0）",
            ChatColor.YELLOW + "团队共享钱包：" + ChatColor.WHITE + GamblerPaper.fmt(g.wallet) + " Sitcoins",
            ChatColor.DARK_GRAY + "仅限「" + g.world + "」世界使用 · 离开自动收回",
            ChatColor.DARK_GRAY + "丢失后重新进服自动补发"
        ));
        m.setEnchantmentGlintOverride(true);
        m.getPersistentDataContainer().set(GamblerPaper.MENU_KEY, PersistentDataType.BYTE, (byte) 1);
        it.setItemMeta(m);
        return it;
    }

    /** 针对具体玩家生成带个人金额的菜单物品 */
    public ItemStack menuItem(Player p) {
        ItemStack it = menuItem();
        ItemMeta m = it.getItemMeta();
        GamblerPaper.Stats s = g.stats(p.getUniqueId());
        m.setLore(Arrays.asList(
            ChatColor.GRAY + "打开 玩法 / 商店 / 股票 入口",
            ChatColor.GREEN + "我的钱：" + ChatColor.WHITE + GamblerPaper.fmt(s.net()) + " Sitcoins"
                + ChatColor.DARK_GRAY + "（赚 " + GamblerPaper.fmt(s.earned) + " / 花 " + GamblerPaper.fmt(s.spent) + "）",
            ChatColor.YELLOW + "团队共享钱包：" + ChatColor.WHITE + GamblerPaper.fmt(g.wallet) + " Sitcoins",
            ChatColor.DARK_GRAY + "仅限「" + g.world + "」世界使用 · 离开自动收回",
            ChatColor.DARK_GRAY + "丢失后重新进服自动补发"
        ));
        it.setItemMeta(m);
        return it;
    }

    /** 玩家进服时补齐菜单物品；已有则不重复发放 */
    public void giveMenuItem(Player p) {
        for (ItemStack it : p.getInventory().getContents()) {
            if (isMenuItem(it)) return;
        }
        ItemStack gift = menuItem(p);
        if (p.getInventory().firstEmpty() >= 0) p.getInventory().addItem(gift);
        else p.getWorld().dropItemNaturally(p.getLocation(), gift);
    }

    /** 离开指定世界时收回菜单时钟，主世界背包不放 Gambler 物品 */
    public void takeMenuItem(Player p) {
        ItemStack[] contents = p.getInventory().getContents();
        for (int i = 0; i < contents.length; i++) {
            if (isMenuItem(contents[i])) p.getInventory().setItem(i, null);
        }
    }

    /** 刷新背包里菜单时钟上的「我的钱」与团队钱包，金额变化后不刷新也不会过期 */
    public void refreshMenuItem(Player p) {
        if (!g.inWorld(p)) { takeMenuItem(p); return; }
        ItemStack[] contents = p.getInventory().getContents();
        for (int i = 0; i < contents.length; i++) {
            if (!isMenuItem(contents[i])) continue;
            ItemMeta old = contents[i].getItemMeta();
            ItemMeta fresh = menuItem(p).getItemMeta();
            if (old != null && old.getLore() != null && old.getLore().equals(fresh.getLore())) continue;
            contents[i].setItemMeta(fresh);
        }
    }

    private ItemStack item(Material mat, String name, String... lore) {
        ItemStack it = new ItemStack(mat);
        ItemMeta m = it.getItemMeta();
        m.setDisplayName(name);
        if (lore.length > 0) m.setLore(Arrays.asList(lore));
        it.setItemMeta(m);
        return it;
    }

    private ItemStack glow(Material mat, String name, String... lore) {
        ItemStack it = item(mat, name, lore);
        ItemMeta m = it.getItemMeta();
        m.setEnchantmentGlintOverride(true);
        it.setItemMeta(m);
        return it;
    }

    private Inventory base(String title) {
        Inventory inv = Bukkit.createInventory(null, SIZE, title);
        ItemStack filler = item(Material.GRAY_STAINED_GLASS_PANE, " ");
        for (int s = 0; s < SIZE; s++) inv.setItem(s, filler);
        return inv;
    }

    /** 主菜单：玩法 / 商店 / 股票 三大入口 */
    public void open(Player p) {
        if (!g.requireWorld(p)) return;
        if (!g.gameOn) { p.sendMessage(GamblerPaper.TAG + ChatColor.YELLOW + "玩法已暂停"); return; }
        Inventory inv = base(ChatColor.AQUA + "" + ChatColor.BOLD + "✦ Gambler · 主菜单");
        views.put(inv, "main");

        inv.setItem(11, glow(Material.TOTEM_OF_UNDYING,
            ChatColor.GOLD + "" + ChatColor.BOLD + "🎮 玩法",
            ChatColor.GRAY + "老虎机 / 轮盘 / 幸运工作台 / 赛跑",
            ChatColor.GRAY + "工作执照 / 幸运光环 / 功能解锁"));
        inv.setItem(13, glow(Material.EMERALD,
            ChatColor.GREEN + "" + ChatColor.BOLD + "🛒 商店",
            ChatColor.GRAY + "执照 / 天赋 / 团队保险 / 末影箱",
            ChatColor.GRAY + "幸运光环 500 币 / 17 项功能解锁"));
        inv.setItem(15, glow(Material.PAPER,
            ChatColor.AQUA + "" + ChatColor.BOLD + "📈 股票",
            ChatColor.GRAY + "10 只股票实时涨跌与买卖",
            ChatColor.GRAY + "每分钟播报行情"));

        inv.setItem(4, item(Material.GOLD_INGOT,
            ChatColor.YELLOW + "团队共享钱包：" + ChatColor.WHITE + GamblerPaper.fmt(g.wallet) + " Sitcoins",
            ChatColor.GRAY + "保险剩余 " + g.insurance + " 次"));
        inv.setItem(22, item(Material.BOOK, ChatColor.GRAY + "输入 /gambler help 查看全部命令"));
        p.openInventory(inv);
    }

    /** 玩法子菜单：所有小游戏与工作台直达 */
    public void openGames(Player p) {
        if (!g.requireWorld(p)) return;
        if (!g.gameOn) { p.sendMessage(GamblerPaper.TAG + ChatColor.YELLOW + "玩法已暂停"); return; }
        Inventory inv = base(ChatColor.AQUA + "" + ChatColor.BOLD + "✦ Gambler · 玩法");
        views.put(inv, "games");

        inv.setItem(10, glow(Material.GOLD_INGOT,
            ChatColor.GOLD + "" + ChatColor.BOLD + "🎰 老虎机",
            ChatColor.GRAY + "5 轴抽奖，默认押注 20 币"));
        inv.setItem(11, glow(Material.CLOCK,
            ChatColor.GOLD + "" + ChatColor.BOLD + "🎡 幸运轮盘",
            ChatColor.GRAY + "红/黑 2×，绿 14×"));
        inv.setItem(12, glow(Material.CRAFTING_TABLE,
            ChatColor.LIGHT_PURPLE + "" + ChatColor.BOLD + "⚒ 幸运工作台",
            ChatColor.GRAY + "放原版物品押注，拉杆开转",
            ChatColor.GRAY + "右键工作台也可打开"));
        inv.setItem(13, glow(Material.HORSE_SPAWN_EGG,
            ChatColor.GREEN + "" + ChatColor.BOLD + "🐎 动物赛跑",
            ChatColor.GRAY + "选动物押注，也可空手右键动物"));
        inv.setItem(14, item(Material.PAPER,
            ChatColor.YELLOW + "" + ChatColor.BOLD + "🎫 刮刮卡",
            ChatColor.GRAY + "从熔炉取产物时掉落，右键刮开"));
        inv.setItem(15, item(Material.IRON_PICKAXE,
            ChatColor.AQUA + "" + ChatColor.BOLD + "🪪 工作执照 / 天赋",
            ChatColor.GRAY + "猎魔 / 伐木 / 矿工 / 渔夫",
            ChatColor.GRAY + "伐木执照砍树自动补种树苗",
            ChatColor.GRAY + "点击打开商店第 1 页"));
        inv.setItem(16, glow(Material.CLOCK,
            ChatColor.LIGHT_PURPLE + "" + ChatColor.BOLD + "✦ 幸运光环",
            ChatColor.GRAY + "500 币 / 3 分钟",
            ChatColor.GRAY + "免疫全部伤害 + 6 格秒杀"));
        inv.setItem(19, item(Material.SHIELD,
            ChatColor.GREEN + "" + ChatColor.BOLD + "🛡 团队保险",
            ChatColor.GRAY + "400 币，死亡保留背包与经验",
            ChatColor.GRAY + "剩余 " + g.insurance + " 次"));
        inv.setItem(20, item(Material.END_CRYSTAL,
            ChatColor.AQUA + "" + ChatColor.BOLD + "🔓 功能解锁",
            ChatColor.GRAY + "方块 / 维度 / 末影龙 等 17 项",
            ChatColor.GRAY + "全队共享，点击打开商店解锁区"));
        inv.setItem(21, item(Material.PAPER,
            ChatColor.AQUA + "" + ChatColor.BOLD + "📈 股票行情",
            ChatColor.GRAY + "点击打开 10 只股票交易"));
        inv.setItem(26, item(Material.ARROW, ChatColor.GRAY + "← 返回主菜单"));
        p.openInventory(inv);
    }

    @EventHandler
    public void onClick(InventoryClickEvent e) {
        if (!(e.getWhoClicked() instanceof Player p) || !g.inWorld(p)) return;
        String page = views.get(e.getView().getTopInventory());
        if (page == null) return;
        e.setCancelled(true);
        int slot = e.getRawSlot();
        if (slot >= SIZE) return;

        if (page.equals("main")) {
            switch (slot) {
                case 11 -> openGames(p);
                case 13 -> g.shop.open(p, 0);
                case 15 -> { g.sendMarketReport(p); g.games.openStock(p); }
                default -> { }
            }
        } else if (page.equals("games")) {
            switch (slot) {
                case 10 -> g.games.openSlot(p, 20);
                case 11 -> g.games.roulette(p, new String[]{"roulette", "20", "red"});
                case 12 -> g.games.openCraft(p);
                case 13 -> g.games.openRace(p);
                case 14 -> p.sendMessage(GamblerPaper.TAG + ChatColor.GRAY + "刮刮卡在熔炉取出产物时自动掉落，拿到后右键刮开");
                case 15 -> g.shop.open(p, 0);
                case 16 -> g.shop.open(p, Shop.PAGE_GOODS);
                case 19 -> g.shop.open(p, Shop.PAGE_GOODS);
                case 20 -> g.shop.open(p, Shop.PAGE_UNLOCKS);
                case 21 -> g.games.openStock(p);
                case 26 -> open(p);
                default -> { }
            }
        }
    }

    @EventHandler
    public void onClose(InventoryCloseEvent e) {
        views.remove(e.getInventory());
    }
}
