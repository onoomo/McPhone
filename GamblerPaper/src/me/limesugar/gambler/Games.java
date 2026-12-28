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

import java.util.*;

/** 老虎机 / 股票 / 动物赛跑 GUI 与轮盘开奖，全部使用标准容器菜单，Geyser 基岩版可直接操作。 */
public class Games implements Listener {

    private final GamblerPaper g;
    private final Map<Inventory, Session> sessions = new HashMap<>();
    private final Map<UUID, Map<String, Integer>> holdings = new HashMap<>();
    private final Map<UUID, Map<String, Double>> holdCost = new HashMap<>();

    private static class Session {
        final String type;
        double bet;
        boolean charged; // 本轮押注是否已扣
        int qty = 1;     // 幸运工作台目标数量
        Session(String type, double bet, boolean charged) {
            this.type = type; this.bet = bet; this.charged = charged;
        }
    }

    private static final Material[] SYMBOLS = {
        Material.APPLE, Material.GOLD_INGOT, Material.DIAMOND, Material.EMERALD, Material.REDSTONE
    };
    private static final String[] SYM_NAMES = {"🍎 苹果", "🪙 金锭", "💎 钻石", "💚 绿宝石", "🔴 红石"};
    private static final double[] SYM_MULT = {1.5, 2.0, 4.0, 5.0, 3.0};

    /** 与 Gambler 原 Mod 一致的 10 只股票，54 格大箱分两排居中展示 */
    private static final String[] STOCK_KEYS = {
        "DIAM", "IRON", "GOLD", "COAL", "FLINT",
        "STEAK", "WOOD", "OBSID", "BLAZE", "PEARL"
    };
    private static final Material[] STOCK_ICONS = {
        Material.DIAMOND, Material.IRON_INGOT, Material.GOLD_INGOT, Material.COAL, Material.FLINT,
        Material.COOKED_BEEF, Material.OAK_LOG, Material.OBSIDIAN, Material.BLAZE_ROD, Material.ENDER_PEARL
    };
    private static final String[] STOCK_NAMES = {
        "钻石", "铁锭", "金锭", "煤炭", "燧石",
        "牛排", "橡木原木", "黑曜石", "烈焰棒", "末影珍珠"
    };
    private static final int[] STOCK_SLOTS = {11, 12, 13, 14, 15, 20, 21, 22, 23, 24};

    private static final Material[] RACE_MOBS = {
        Material.CHICKEN_SPAWN_EGG, Material.COW_SPAWN_EGG, Material.SHEEP_SPAWN_EGG,
        Material.PIG_SPAWN_EGG, Material.HORSE_SPAWN_EGG
    };
    private static final String[] RACE_NAMES = {"🐔 鸡", "🐄 牛", "🐑 羊", "🐖 猪", "🐎 马"};

    public Games(GamblerPaper plugin) { this.g = plugin; }

    private ItemStack item(Material m, String name, String... lore) {
        ItemStack it = new ItemStack(m);
        ItemMeta meta = it.getItemMeta();
        meta.setDisplayName(name);
        if (lore.length > 0) meta.setLore(Arrays.asList(lore));
        it.setItemMeta(meta);
        return it;
    }

    private void put(Inventory inv, int slot, ItemStack it) {
        if (slot < inv.getSize()) inv.setItem(slot, it);
    }

    // ---------- 老虎机 ----------

    public void openSlot(Player p, double bet) {
        if (!g.gameOn) { p.sendMessage(GamblerPaper.TAG + ChatColor.YELLOW + "玩法已暂停"); return; }
        bet = Math.max(1, Math.min(bet, 500));
        if (!g.spend(p, bet)) return;
        Inventory inv = Bukkit.createInventory(null, 27, ChatColor.AQUA + "★ 幸运老虎机 ★");
        put(inv, 11, item(Material.GRAY_STAINED_GLASS_PANE, ChatColor.GRAY + "转轮 1"));
        put(inv, 12, item(Material.GRAY_STAINED_GLASS_PANE, ChatColor.GRAY + "转轮 2"));
        put(inv, 13, item(Material.GRAY_STAINED_GLASS_PANE, ChatColor.GRAY + "转轮 3"));
        put(inv, 14, item(Material.GRAY_STAINED_GLASS_PANE, ChatColor.GRAY + "转轮 4"));
        put(inv, 15, item(Material.GRAY_STAINED_GLASS_PANE, ChatColor.GRAY + "转轮 5"));
        put(inv, 22, item(Material.EMERALD, ChatColor.GREEN + "▶ 点击拉杆开奖",
            ChatColor.GRAY + "押注 " + GamblerPaper.fmt(bet) + " Sitcoins（已扣）",
            ChatColor.GRAY + "5连×20 / 4连×6 / 3连×2"));
        sessions.put(inv, new Session("slot", bet, true));
        p.openInventory(inv);
    }

    private void spinSlot(Player p, Inventory inv, Session s) {
        Random r = new Random();
        // 轻微幸运加成：35% 概率让后两轴跟随第一轴，制造 3~5 连的机会
        int first = r.nextInt(SYMBOLS.length);
        boolean lucky = r.nextDouble() < 0.35;
        int[] res = new int[5];
        for (int i = 0; i < 5; i++) res[i] = (lucky && i > 0 && r.nextDouble() < 0.72) ? first : r.nextInt(SYMBOLS.length);
        int maxRun = 1, run = 1;
        for (int i = 1; i < 5; i++) {
            if (res[i] == res[i - 1]) { run++; maxRun = Math.max(maxRun, run); } else run = 1;
        }
        double mult = maxRun >= 5 ? 20 : maxRun == 4 ? 6 : maxRun == 3 ? 2 : 0;
        String dim = p.getWorld().getName().toLowerCase();
        double dimMult = dim.contains("the_end") || dim.contains("end") ? 2.0
            : dim.contains("nether") ? 1.5 : 1.0;
        for (int i = 0; i < 5; i++) {
            put(inv, 11 + i, item(SYMBOLS[res[i]], ChatColor.WHITE + SYM_NAMES[res[i]]));
        }
        if (mult > 0) {
            double win = Math.round(s.bet * mult * dimMult * SYM_MULT[res[0]] / 10.0) * 10.0;
            g.payout(p, win);
            p.sendMessage(GamblerPaper.TAG + ChatColor.GOLD + "★ " + maxRun + " 连！赢得 " +
                GamblerPaper.fmt(win) + " Sitcoins ★");
        } else {
            p.sendMessage(GamblerPaper.TAG + ChatColor.GRAY + "没连上，再来一把？");
        }
        s.charged = false;
        put(inv, 22, item(Material.EMERALD, ChatColor.GREEN + "▶ 再拉一次（押注 " +
            GamblerPaper.fmt(s.bet) + "）", ChatColor.GRAY + "点击扣款并开奖 / ESC 关闭"));
    }

    // ---------- 轮盘（命令直接开奖） ----------

    public void roulette(Player p, String[] args) {
        if (!g.gameOn) { p.sendMessage(GamblerPaper.TAG + ChatColor.YELLOW + "玩法已暂停"); return; }
        double bet = args.length > 1 ? safe(args[1], 20) : 20;
        String color = args.length > 2 ? args[2].toLowerCase(Locale.US) : "red";
        if (!color.equals("red") && !color.equals("black") && !color.equals("green")) {
            p.sendMessage(GamblerPaper.TAG + ChatColor.RED + "用法：/gambler roulette [赌注] red|black|green");
            return;
        }
        if (!g.spend(p, bet)) return;
        Random r = new Random();
        double q = r.nextDouble();
        String hit = q < 0.48 ? "red" : q < 0.96 ? "black" : "green";
        double mult = color.equals("green") ? 14 : 2;
        p.sendMessage(GamblerPaper.TAG + ChatColor.GRAY + "轮盘停在 " +
            (hit.equals("red") ? ChatColor.RED + "红色" : hit.equals("black") ? ChatColor.DARK_GRAY + "黑色" : ChatColor.GREEN + "绿色"));
        if (hit.equals(color)) {
            double win = Math.round(bet * mult);
            g.payout(p, win);
            p.sendMessage(GamblerPaper.TAG + ChatColor.GREEN + "★ 押中！赢得 " + GamblerPaper.fmt(win) + " Sitcoins ★");
        } else {
            p.sendMessage(GamblerPaper.TAG + ChatColor.GRAY + "未押中，损失 " + GamblerPaper.fmt(bet));
        }
    }

    private double safe(String s, double def) {
        try { return Math.max(1, Math.min(Double.parseDouble(s), 500)); } catch (Exception e) { return def; }
    }

    // ---------- 股票市场 ----------

    public void openStock(Player p) {
        if (!g.gameOn) { p.sendMessage(GamblerPaper.TAG + ChatColor.YELLOW + "玩法已暂停"); return; }
        migrateOldHoldings(p);
        Inventory inv = Bukkit.createInventory(null, 54, ChatColor.AQUA + "📈 Sitcoins 股市 · 10 只股票");
        renderStock(inv, p);
        sessions.put(inv, new Session("stock", 0, false));
        p.openInventory(inv);
    }

    /** 旧版 4 股迁移：按旧价折现返还，避免升级后持仓凭空消失 */
    private void migrateOldHoldings(Player p) {
        Map<String, Integer> hs = holdings.get(p.getUniqueId());
        if (hs == null) return;
        double refund = 0;
        for (String old : List.of("SITC", "EMRL", "REDS")) {
            Integer q = hs.remove(old);
            if (q != null && q > 0) refund += q * (old.equals("SITC") ? 100 : old.equals("EMRL") ? 80 : 45);
        }
        if (refund > 0) {
            g.payout(p, refund);
            p.sendMessage(GamblerPaper.TAG + ChatColor.GREEN + "旧版股票已折现返还 " + GamblerPaper.fmt(refund) + " 币，已切换为 10 只新股票");
        }
    }

    public void refreshStock(Player p) {
        Inventory inv = p.getOpenInventory() != null ? p.getOpenInventory().getTopInventory() : null;
        if (inv != null && sessions.containsKey(inv) && "stock".equals(sessions.get(inv).type)) renderStock(inv, p);
    }

    private void renderStock(Inventory inv, Player p) {
        Map<String, Integer> hs = holdings.computeIfAbsent(p.getUniqueId(), k -> new HashMap<>());
        Map<String, Double> cs = holdCost.computeIfAbsent(p.getUniqueId(), k -> new HashMap<>());
        for (int slot = 0; slot < inv.getSize(); slot++)
            put(inv, slot, item(Material.LIGHT_BLUE_STAINED_GLASS_PANE, " "));
        for (int i = 0; i < STOCK_KEYS.length; i++) {
            String k = STOCK_KEYS[i];
            double price = g.stocks.getOrDefault(k, GamblerPaper.STOCK_DEFS.get(k)[0]);
            double[] range = GamblerPaper.STOCK_DEFS.get(k);
            int qty = hs.getOrDefault(k, 0);
            double cost = cs.getOrDefault(k, 0.0);
            double pnl = qty * price - cost;
            String pnlText = qty <= 0 ? ChatColor.DARK_GRAY + "暂无持仓"
                : (pnl >= 0 ? ChatColor.GREEN + "浮盈 +" + GamblerPaper.fmt(pnl)
                            : ChatColor.RED + "浮亏 " + GamblerPaper.fmt(pnl));
            put(inv, STOCK_SLOTS[i], item(STOCK_ICONS[i],
                ChatColor.GOLD + k + " " + ChatColor.YELLOW + STOCK_NAMES[i] + ChatColor.WHITE + "  " +
                    GamblerPaper.fmt(price) + " 币  " + g.trendText(k),
                ChatColor.GRAY + "前价 " + GamblerPaper.fmt(g.prevStocks.getOrDefault(k, price)) +
                    " ｜ 区间 " + GamblerPaper.fmt(range[1]) + "~" + GamblerPaper.fmt(range[2]),
                ChatColor.GRAY + "近 5 次走势：" + g.historyArrows(k),
                ChatColor.GRAY + "持有 " + qty + " 股 ｜ " + pnlText,
                ChatColor.AQUA + "左键买 1 股 ｜ 右键卖 1 股"));
        }
        put(inv, 40, item(Material.BOOK, ChatColor.AQUA + "📈 涨跌怎么看？",
            ChatColor.GREEN + "▲+x%" + ChatColor.GRAY + " 涨 / " + ChatColor.RED + "▼-x%" + ChatColor.GRAY + " 跌（相对上一分钟）",
            ChatColor.GRAY + "「近 5 次走势」箭头连起来就是短期趋势",
            ChatColor.GRAY + "每分钟刷新并广播领涨/领跌，/gambler stock 可看完整行情表",
            ChatColor.GRAY + "首次进下界/末地会引发暴涨暴跌"));
    }

    private void stockClick(Player p, Inventory inv, int slot, boolean right) {
        int idx = -1;
        for (int i = 0; i < STOCK_SLOTS.length; i++) if (STOCK_SLOTS[i] == slot) { idx = i; break; }
        if (idx < 0) return;
        String k = STOCK_KEYS[idx];
        Map<String, Integer> hs = holdings.computeIfAbsent(p.getUniqueId(), x -> new HashMap<>());
        Map<String, Double> cs = holdCost.computeIfAbsent(p.getUniqueId(), x -> new HashMap<>());
        double price = g.stocks.get(k);
        if (!right) {
            if (!g.spend(p, price)) return;
            hs.merge(k, 1, Integer::sum);
            cs.merge(k, price, Double::sum);
            p.sendMessage(GamblerPaper.TAG + ChatColor.GREEN + "买入 1 股 " + k + "（" +
                GamblerPaper.fmt(price) + " 币）" + g.trendText(k));
        } else {
            int q = hs.getOrDefault(k, 0);
            if (q <= 0) { p.sendMessage(GamblerPaper.TAG + ChatColor.GRAY + "你没有 " + k + " 持仓"); return; }
            hs.put(k, q - 1);
            double avg = cs.getOrDefault(k, 0.0) / q;
            cs.put(k, Math.max(0, cs.getOrDefault(k, 0.0) - avg));
            g.payout(p, price);
            p.sendMessage(GamblerPaper.TAG + ChatColor.AQUA + "卖出 1 股 " + k + "（+" +
                GamblerPaper.fmt(price) + " 币）" + g.trendText(k));
        }
        renderStock(inv, p);
    }

    // ---------- 幸运工作台：原版机制（9 格物品押注 + 自选目标 + 拉杆转轮） ----------

    private static final int[] WAGER_GRID = {9, 10, 11, 12, 13, 14, 15, 16, 17};
    private static final int TARGET_SLOT = 19;
    private static final int[] QTY_SLOTS = {21, 22, 23, 24};
    private static final int[] QTY_VALUES = {1, 8, 16, 64};
    private static final int CRAFT_INFO_SLOT = 28;
    private static final int CRAFT_GO_SLOT = 25;
    // 原版限制：末影之眼 / 烈焰粉 / 末影箱 / 末影水晶不能作为目标
    private static final Set<String> RESTRICTED_TARGETS = Set.of(
        "ENDER_EYE", "BLAZE_POWDER", "ENDER_CHEST", "END_CRYSTAL");

    /** 原版公式：min(0.9, max(0.001, 0.9 × 押注价值 ÷ 目标价值)) */
    private double craftChance(double wagerValue, double targetValue, int qty) {
        if (wagerValue <= 0 || targetValue <= 0) return 0;
        return Math.min(0.90, Math.max(0.001, 0.90 * wagerValue / (targetValue * qty)));
    }

    private boolean isCraftEditable(int slot) {
        for (int s : WAGER_GRID) if (s == slot) return true;
        return slot == TARGET_SLOT;
    }

    public void openCraft(Player p) {
        if (!g.gameOn) { p.sendMessage(GamblerPaper.TAG + ChatColor.YELLOW + "玩法已暂停"); return; }
        Inventory inv = Bukkit.createInventory(null, 54, ChatColor.AQUA + "🎲 幸运工作台");
        Session s = new Session("craft", 0, false);
        s.qty = 1;
        sessions.put(inv, s);
        renderCraftDecor(inv, s);
        p.openInventory(inv);
    }

    private void renderCraftDecor(Inventory inv, Session s) {
        for (int i = 0; i < inv.getSize(); i++)
            put(inv, i, item(Material.LIGHT_BLUE_STAINED_GLASS_PANE, " "));
        for (int slot : WAGER_GRID) inv.setItem(slot, null);
        inv.setItem(TARGET_SLOT, null);
        for (int i = 0; i < QTY_SLOTS.length; i++) {
            put(inv, QTY_SLOTS[i], item(Material.GOLD_INGOT,
                ChatColor.YELLOW + "目标数量 ×" + QTY_VALUES[i] +
                    (s.qty == QTY_VALUES[i] ? ChatColor.GREEN + " ★" : ""),
                ChatColor.GRAY + "点击切换"));
        }
        put(inv, CRAFT_GO_SLOT, item(Material.LEVER,
            ChatColor.GREEN + "▶ 拉动拉杆 · 开始转盘",
            ChatColor.GRAY + "赢了得目标物品，输了押注物品没收"));
        updateCraftInfo(inv, s);
    }

    private void updateCraftInfo(Inventory inv, Session s) {
        double wager = ItemValues.total(Arrays.copyOfRange(inv.getContents(), 9, 18));
        ItemStack target = inv.getItem(TARGET_SLOT);
        if (target == null || target.getType() == Material.AIR) {
            put(inv, CRAFT_INFO_SLOT, item(Material.BOOK, ChatColor.AQUA + "🎲 幸运工作台",
                ChatColor.GRAY + "① 上方 9 格放入任意物品作为押注",
                ChatColor.GRAY + "② 中间「目标槽」放入你想赌到的物品",
                ChatColor.GRAY + "③ 选数量、拉拉杆转轮（目标槽不消耗）"));
            return;
        }
        double unit = ItemValues.value(target);
        double targetTotal = unit * s.qty;
        double pct = craftChance(wager, unit, s.qty) * 100;
        put(inv, CRAFT_INFO_SLOT, item(Material.BOOK, ChatColor.AQUA + "🎲 幸运工作台",
            ChatColor.GRAY + "押注估值：" + ChatColor.GOLD + GamblerPaper.fmt(wager) + " 币",
            ChatColor.GRAY + "目标：" + target.getType().name() + " ×" + s.qty +
                "（估值 " + GamblerPaper.fmt(targetTotal) + " 币）",
            ChatColor.GREEN + "成功率：" + String.format(Locale.US, "%.1f%%", pct) +
                ChatColor.GRAY + "（0.9×押注÷目标，封顶 90%）",
            ChatColor.GRAY + "拉杆开转：赢了得目标，输了押注没收"));
    }

    private void craftClick(Player p, Inventory inv, Session s, int slot) {
        for (int i = 0; i < QTY_SLOTS.length; i++) {
            if (QTY_SLOTS[i] == slot) {
                s.qty = QTY_VALUES[i];
                renderCraftDecor(inv, s);
                return;
            }
        }
        if (slot != CRAFT_GO_SLOT) return;
        ItemStack target = inv.getItem(TARGET_SLOT);
        if (target == null || target.getType() == Material.AIR) {
            p.sendMessage(GamblerPaper.TAG + ChatColor.YELLOW + "请先在中间「目标槽」放入想赌到的物品");
            return;
        }
        if (RESTRICTED_TARGETS.contains(target.getType().name())) {
            p.sendMessage(GamblerPaper.TAG + ChatColor.RED + "该物品为进度关键物品，不能作为转盘目标");
            return;
        }
        double wager = ItemValues.total(Arrays.copyOfRange(inv.getContents(), 9, 18));
        if (wager <= 0) {
            p.sendMessage(GamblerPaper.TAG + ChatColor.YELLOW + "请先在上方 9 格放入押注物品");
            return;
        }
        double chance = craftChance(wager, ItemValues.value(target), s.qty);
        boolean win = new Random().nextDouble() < chance;
        for (int g : WAGER_GRID) inv.setItem(g, null); // 押注无论输赢都扣除
        if (win) {
            ItemStack out = new ItemStack(target.getType(), s.qty);
            if (p.getInventory().firstEmpty() >= 0) p.getInventory().addItem(out);
            else p.getWorld().dropItemNaturally(p.getLocation(), out);
            p.sendMessage(GamblerPaper.TAG + ChatColor.GREEN + "🎲 转盘命中（" +
                String.format(Locale.US, "%.1f%%", chance * 100) + "）！获得 " +
                target.getType().name() + " ×" + s.qty);
            if (new Random().nextDouble() < 0.15) {
                ItemStack aura = g.auraItem();
                if (p.getInventory().firstEmpty() >= 0) p.getInventory().addItem(aura);
                else p.getWorld().dropItemNaturally(p.getLocation(), aura);
                p.sendMessage(GamblerPaper.TAG + ChatColor.AQUA + "★ 额外掉落「幸运光环」道具，右键开启 3 分钟无敌+6 格秒杀！");
            }
        } else {
            p.sendMessage(GamblerPaper.TAG + ChatColor.RED + "🎲 转盘落空（" +
                String.format(Locale.US, "%.1f%%", chance * 100) + "），押注物品（估值 " +
                GamblerPaper.fmt(wager) + " 币）已没收");
        }
        updateCraftInfo(inv, s);
    }

    private void returnItem(Player p, ItemStack it) {
        if (it == null || it.getType() == Material.AIR) return;
        if (p.getInventory().firstEmpty() >= 0) p.getInventory().addItem(it);
        else p.getWorld().dropItemNaturally(p.getLocation(), it);
    }

    // ---------- 动物赛跑 ----------

    public void openRace(Player p) {
        if (!g.gameOn) { p.sendMessage(GamblerPaper.TAG + ChatColor.YELLOW + "玩法已暂停"); return; }
        Inventory inv = Bukkit.createInventory(null, 27, ChatColor.AQUA + "🏇 动物赛跑 · 押 20 币");
        for (int i = 0; i < 5; i++) {
            put(inv, 10 + i, item(RACE_MOBS[i], ChatColor.YELLOW + "赛道 " + (i + 1) + "：" + RACE_NAMES[i],
                ChatColor.GRAY + "点击押注 20 Sitcoins，押中 ×5"));
        }
        put(inv, 22, item(Material.HAY_BLOCK, ChatColor.GRAY + "点击对应动物下注", ChatColor.GRAY + "ESC 关闭"));
        sessions.put(inv, new Session("race", 20, false));
        p.openInventory(inv);
    }

    private void raceClick(Player p, int slot) {
        int pick = slot - 10;
        if (pick < 0 || pick >= 5) return;
        if (!g.spend(p, 20)) return;
        int winner = new Random().nextInt(5);
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 5; i++) sb.append(i == winner ? ChatColor.GREEN : ChatColor.GRAY)
            .append(RACE_NAMES[i]).append(ChatColor.RESET).append("  ");
        for (Player near : Bukkit.getOnlinePlayers()) {
            if (g.inWorld(near) && near.getWorld().equals(p.getWorld()) && near.getLocation().distanceSquared(p.getLocation()) < 1024) {
                near.sendMessage(GamblerPaper.TAG + ChatColor.AQUA + p.getName() + " 押注 " + RACE_NAMES[pick] +
                    " → 冠军：" + RACE_NAMES[winner]);
                near.sendMessage(ChatColor.GRAY + "  " + sb);
            }
        }
        if (pick == winner) {
            g.payout(p, 100);
            p.sendMessage(GamblerPaper.TAG + ChatColor.GOLD + "★ 押中冠军！赢得 100 Sitcoins ★");
        } else {
            p.sendMessage(GamblerPaper.TAG + ChatColor.GRAY + "冠军不是它，下次好运～");
        }
    }

    // ---------- GUI 点击路由 ----------

    @EventHandler
    public void onClick(InventoryClickEvent e) {
        final Inventory inv = e.getView().getTopInventory();
        Session s = sessions.get(inv);
        if (s == null || !(e.getWhoClicked() instanceof Player p) || !g.inWorld(p)) return;
        int slot = e.getRawSlot();
        boolean editable = "craft".equals(s.type) && isCraftEditable(slot)
            && e.getClickedInventory() == inv;
        if (!editable) e.setCancelled(true);
        if (e.getClickedInventory() != inv) return;
        if (editable) {
            // 押注网格/目标槽允许自由放入取出，下一 tick 刷新成功率说明
            Bukkit.getScheduler().runTask(g, () -> updateCraftInfo(inv, s));
            return;
        }
        switch (s.type) {
            case "slot" -> {
                if (slot == 22) {
                    if (!s.charged && !g.spend(p, s.bet)) return;
                    s.charged = false;
                    spinSlot(p, inv, s);
                }
            }
            case "stock" -> stockClick(p, inv, slot, e.isRightClick());
            case "craft" -> craftClick(p, inv, s, slot);
            case "race" -> raceClick(p, slot);
        }
    }

    @EventHandler
    public void onClose(InventoryCloseEvent e) {
        final Inventory inv = e.getView().getTopInventory();
        Session s = sessions.remove(inv);
        if (s != null && "craft".equals(s.type) && e.getPlayer() instanceof Player p) {
            // 未拉杆就关闭：押注物品与目标样板全部退还
            for (int g : WAGER_GRID) returnItem(p, inv.getItem(g));
            returnItem(p, inv.getItem(TARGET_SLOT));
            inv.clear();
        }
    }
}
