package me.limesugar.randommine;

import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.PlayerInventory;

import java.util.*;
import java.util.Base64;

/**
 * 矿场自动生成的两座商店：
 * 左下角第一排第一个 = 矿物换积分（矿场独立积分，不与 GamblerPaper 等外部插件共享）
 * 左下角第二排第一个 = 积分换建筑材料/任意物品（OP 可增删并定价）
 */
public class MineShop implements Listener {

    public static final Material SCORE_BLOCK = Material.LECTERN;
    public static final Material BUILD_BLOCK = Material.BARREL;
    public static final Material TOOL_BLOCK = Material.SMITHING_TABLE;
    public static final Material UPGRADE_BLOCK = Material.ANVIL;   // 中心工具升级铁砧
    public static final Material FISH_BLOCK = Material.CAULDRON;   // 中心池塘旁的渔获收购桶
    public static final Material BOT_CHEST = Material.CHEST; // 每档矿场内机器人产出箱
    public static final Location CENTER_TOOL_SHOP = new Location(null, 3, VoidWorld.WALK_Y, 0); // 中心返回按钮旁的工具商店
    public static final Location CENTER_UPGRADE_BLOCK = new Location(null, -3, VoidWorld.WALK_Y, 0); // 中心工具升级台（与工具商店对称）
    public static final Location CENTER_FISH_SHOP = new Location(null, 7, VoidWorld.WALK_Y, -1); // 中心钓鱼池塘旁渔获收购桶
    /** 工具升级等级：Lv.0 普通 → Lv.5 神话，价格与升级效果见 upgradePrice / applyUpgrade */
    public static final int MAX_UPGRADE_LEVEL = 5;
    private static final String[] UPGRADE_NAMES = {"普通", "精良", "稀有", "史诗", "传说", "神话"};
    private static final double[] UPGRADE_PRICES = {0, 80, 180, 360, 700, 1200};
    /** 钓竿专属升级：Lv.0 普通 → Lv.6 神话，速度 / 数量 / 稀有度 / 售价加成逐级提升 */
    public static final int MAX_ROD_LEVEL = 6;
    public static final int ROD_MAX_DURABILITY = 10; // 矿场钓竿耐久上限（10 点，每钓一次扣 1 点）
    public static final double ROD_REPAIR_PRICE = 20.0; // 钓竿修复耐久积分
    public static final double MINE_ROD_PRICE = 1000.0; // 矿场专属钓竿兑换价（仅矿场世界可用）
    public static final String MINE_ROD_LORE = ChatColor.GOLD + "[矿场专属钓竿]";
    public static final String BOUND_LORE = ChatColor.AQUA + "[矿场绑定 · 不可带出]";
    private static final String[] ROD_NAMES = {"普通", "灵巧", "幸运", "宝藏", "深渊", "传说", "神话"};
    private static final double[] ROD_PRICES = {0, 60, 140, 280, 520, 900, 1500};
    private static final int[][] ROD_COUNT = {{1, 1}, {1, 1}, {2, 2}, {2, 3}, {3, 4}, {4, 5}, {5, 6}};
    private static final int[] ROD_MIN_TICKS = {60, 50, 42, 36, 30, 26, 22};
    private static final int[] ROD_MAX_TICKS = {100, 85, 72, 62, 52, 44, 38};
    private static final double[] ROD_RARE = {1.0, 1.25, 1.6, 2.2, 3.2, 4.5, 7.0};
    private static final int[] ROD_BONUS = {0, 10, 20, 30, 45, 60, 80};
    public static final int[] SLOTS = {
            10,11,12,13,14,15,16, 19,20,21,22,23,24,25,
            28,29,30,31,32,33,34, 37,38,39,40,41,42,43,
            46,47,48,50,51,52
    };
    public static final Material[] BUILD_CATALOG = {
            Material.STONE, Material.COBBLESTONE, Material.DEEPSLATE, Material.DIRT, Material.GRASS_BLOCK,
            Material.OAK_PLANKS, Material.OAK_LOG, Material.SPRUCE_PLANKS, Material.BRICKS, Material.STONE_BRICKS,
            Material.SANDSTONE, Material.GLASS, Material.QUARTZ_BLOCK, Material.OBSIDIAN, Material.GLOWSTONE,
            Material.SEA_LANTERN, Material.IRON_BLOCK, Material.GOLD_BLOCK, Material.DIAMOND_BLOCK, Material.EMERALD_BLOCK,
            Material.LAPIS_BLOCK, Material.REDSTONE_BLOCK, Material.COAL_BLOCK, Material.COPPER_BLOCK,
            Material.OAK_STAIRS, Material.STONE_STAIRS, Material.OAK_SLAB, Material.STONE_SLAB,
            Material.COBBLESTONE_WALL, Material.GLASS_PANE, Material.TORCH, Material.LANTERN,
            Material.JACK_O_LANTERN, Material.CRAFTING_TABLE, Material.FURNACE, Material.CHEST, Material.BARREL,
            Material.HAY_BLOCK, Material.WHITE_WOOL, Material.WHITE_CONCRETE, Material.LIGHT_BLUE_CONCRETE, Material.BLUE_CONCRETE,
            Material.TORCH, Material.LANTERN, Material.BREAD, Material.COOKED_BEEF, Material.GOLDEN_APPLE,
            Material.IRON_INGOT, Material.GOLD_INGOT, Material.DIAMOND, Material.EMERALD, Material.COAL,
            Material.EXPERIENCE_BOTTLE, Material.ENDER_PEARL, Material.IRON_PICKAXE, Material.DIAMOND_PICKAXE,
            Material.IRON_SWORD, Material.DIAMOND_SWORD, Material.BOW, Material.ARROW, Material.SHIELD,
            Material.LEATHER_CHESTPLATE, Material.IRON_CHESTPLATE, Material.DIAMOND_CHESTPLATE,
            Material.MINECART, Material.OAK_BOAT, Material.BUCKET, Material.WATER_BUCKET, Material.COMPASS,
            Material.WRITTEN_BOOK, Material.ENCHANTED_BOOK, Material.TOTEM_OF_UNDYING, Material.ELYTRA,
            Material.REDSTONE, Material.REPEATER, Material.LEVER, Material.OAK_BUTTON
    };

    public static class BuildEntry {
        public int amount;
        public double price;
        public BuildEntry(int amount, double price) {
            this.amount = amount;
            this.price = price;
        }
    }

    public static class ShopHolder implements InventoryHolder {
        public final String page;
        public final int mineId;
        public ShopHolder(String page, int mineId) { this.page = page; this.mineId = mineId; }
        @Override public Inventory getInventory() { return null; }
    }

    public final RandomMinePaper plugin;
    public final NamespacedKey SHOP_KEY;
    public final NamespacedKey OUTSIDE_KEY;
    public final NamespacedKey UPGRADE_KEY;
    public final NamespacedKey ROD_KEY;
    public final NamespacedKey ROD_BONUS_KEY;
    public final NamespacedKey ROD_OWN_KEY;
    public final NamespacedKey BOUND_KEY;
    public final NamespacedKey CATCH_KEY;
    public static final String SHOP_LORE = ChatColor.DARK_GRAY + "[矿场商店兑换]";
    public boolean enabled = true;
    /** 矿场与其他世界背包彻底隔离：进入时给外部物品打标，离开时原样保留，不误删 Gambler 等插件物品 */
    public boolean keepOutsideItems = true;
    public final LinkedHashMap<Material, Double> orePrices = new LinkedHashMap<>();
    /** 矿场填充方块收购价（每组 64 个的积分，如圆石 64 个 = 12 积分） */
    public final LinkedHashMap<Material, Double> fillPrices = new LinkedHashMap<>();
    public final LinkedHashMap<Material, Double> fishPrices = new LinkedHashMap<>();
    public final LinkedHashMap<Material, BuildEntry> buildItems = new LinkedHashMap<>();
    public final LinkedHashMap<Material, BuildEntry> toolItems = new LinkedHashMap<>();
    public final Map<UUID, Double> localPoints = new HashMap<>();
    /** 离开矿场时被寄存的矿场绑定工具，再次进入矿场自动归还 */
    public final Map<UUID, List<ItemStack>> boundStash = new HashMap<>();
    /** 进入矿场时被寄存的外部随身物品与鞘翅（slot:base64），离开矿场原样归还 */
    public final Map<UUID, List<String>> outsideStash = new HashMap<>();
    public final Set<UUID> welcomeGiven = new HashSet<>();
    public double welcomePoints = 200;

    public MineShop(RandomMinePaper plugin) {
        this.plugin = plugin;
        this.SHOP_KEY = new NamespacedKey(plugin, "shop_bought");
        this.OUTSIDE_KEY = new NamespacedKey(plugin, "outside_item");
        this.UPGRADE_KEY = new NamespacedKey(plugin, "upgrade_level");
        this.ROD_KEY = new NamespacedKey(plugin, "rod_level");
        this.ROD_BONUS_KEY = new NamespacedKey(plugin, "rod_bonus");
        this.ROD_OWN_KEY = new NamespacedKey(plugin, "rod_exclusive");
        this.BOUND_KEY = new NamespacedKey(plugin, "void_bound");
        this.CATCH_KEY = new NamespacedKey(plugin, "mine_catch");
        defaults();
    }

    /** 钓竿当前实际最大耐久（优先取 Paper 的 max_damage 覆盖值） */
    public static int rodMaxDurability(ItemStack rod) {
        if (rod == null || rod.getType() != Material.FISHING_ROD) return 0;
        ItemMeta meta = rod.getItemMeta();
        if (meta instanceof org.bukkit.inventory.meta.Damageable) {
            org.bukkit.inventory.meta.Damageable d = (org.bukkit.inventory.meta.Damageable) meta;
            if (d.hasMaxDamage() && d.getMaxDamage() > 0) return d.getMaxDamage();
        }
        return rod.getType().getMaxDurability();
    }

    /** 将矿场钓竿耐久上限固定为 10 点，并约束当前损伤值 */
    public static void applyRodDurability(ItemStack rod) {
        if (rod == null || rod.getType() != Material.FISHING_ROD) return;
        ItemMeta meta = rod.getItemMeta();
        if (!(meta instanceof org.bukkit.inventory.meta.Damageable)) return;
        org.bukkit.inventory.meta.Damageable d = (org.bukkit.inventory.meta.Damageable) meta;
        d.setMaxDamage(ROD_MAX_DURABILITY);
        if (d.getDamage() > ROD_MAX_DURABILITY - 1) d.setDamage(ROD_MAX_DURABILITY - 1);
        rod.setItemMeta(meta);
    }

    /** 给商店兑换物品打标记（PDC + 可见 lore）；工具与装备自动绑定矿场，不可带出 */
    public ItemStack markShopItem(ItemStack it) {
        if (it == null || it.getType().isAir()) return it;
        applyRodDurability(it);
        ItemMeta meta = it.getItemMeta();
        if (meta == null) return it;
        meta.getPersistentDataContainer().set(SHOP_KEY, PersistentDataType.BYTE, (byte) 1);
        List<String> lore = meta.hasLore() ? new ArrayList<>(meta.getLore()) : new ArrayList<>();
        lore.removeIf(s -> s != null && s.contains("矿场商店兑换"));
        if (!lore.contains(SHOP_LORE)) lore.add(SHOP_LORE);
        meta.setLore(lore);
        it.setItemMeta(meta);
        if (isToolType(it.getType())) markBoundTool(it);
        return it;
    }

    public boolean isShopItem(ItemStack it) {
        if (it == null || it.getType().isAir()) return false;
        ItemMeta meta = it.getItemMeta();
        if (meta == null) return false;
        if (Byte.valueOf((byte) 1).equals(meta.getPersistentDataContainer().get(SHOP_KEY, PersistentDataType.BYTE))) return true;
        return meta.hasLore() && meta.getLore().stream().anyMatch(s -> s != null && s.contains("矿场商店兑换"));
    }

    /** 工具/武器/装备等耐久物品，或在工具商店上架过的物品 */
    private boolean isToolType(Material m) {
        return m != null && (m.getMaxDurability() > 0 || toolItems.containsKey(m));
    }

    /** 是否为矿场专属钓竿（仅 minevoid 世界可用，带出后失效） */
    public boolean isMineRod(ItemStack it) {
        if (!isFishingRod(it)) return false;
        ItemMeta meta = it.getItemMeta();
        if (meta == null) return false;
        if (Byte.valueOf((byte) 1).equals(meta.getPersistentDataContainer().get(ROD_OWN_KEY, PersistentDataType.BYTE))) return true;
        return meta.hasLore() && meta.getLore().contains(MINE_ROD_LORE);
    }

    /** 给钓竿补上矿场专属标记与「带出失效」说明，不覆盖等级与附魔 */
    public ItemStack tagMineRod(ItemStack it) {
        if (!isFishingRod(it)) return it;
        ItemMeta meta = it.getItemMeta();
        if (meta == null) return it;
        meta.getPersistentDataContainer().set(ROD_OWN_KEY, PersistentDataType.BYTE, (byte) 1);
        List<String> lore = meta.hasLore() ? new ArrayList<>(meta.getLore()) : new ArrayList<>();
        lore.removeIf(s -> s != null && (s.contains(MINE_ROD_LORE) || s.contains("矿场商店兑换")
                || s.contains("带出矿场后无法钓鱼")));
        lore.add(MINE_ROD_LORE);
        lore.add(ChatColor.RED + "仅限矿场世界使用，带出矿场后无法钓鱼");
        meta.setLore(lore);
        it.setItemMeta(meta);
        return it;
    }

    /** 新兑换的矿场专属钓竿：Lv.1 灵巧、10 点耐久、专属附魔与世界绑定 */
    public ItemStack markMineRod(ItemStack it) {
        if (!isFishingRod(it)) return it;
        applyRodEnchants(it, 1);
        applyRodDurability(it);
        ItemMeta meta = it.getItemMeta();
        if (meta != null) {
            meta.getPersistentDataContainer().set(ROD_KEY, PersistentDataType.INTEGER, 1);
            meta.getPersistentDataContainer().set(ROD_BONUS_KEY, PersistentDataType.INTEGER, rodBonusOfLevel(1));
            meta.setDisplayName(ChatColor.AQUA + "【矿场专属钓竿 Lv.1】" + rodName(1) + "钓竿");
            int[] cnt = rodCountRange(1);
            List<String> lore = new ArrayList<>();
            lore.add(ChatColor.GRAY + "咬钩加速 · 单次 " + cnt[0] + "~" + cnt[1] + " 件渔获");
            lore.add(ChatColor.AQUA + "稀有加权 ×" + fmt(rodRareMul(1)) + " · 渔获售价 +" + rodBonusOfLevel(1) + "%");
            lore.add(ChatColor.GOLD + "[矿场钓竿 Lv.1]");
            meta.setLore(lore);
            if (meta instanceof org.bukkit.inventory.meta.Damageable) {
                ((org.bukkit.inventory.meta.Damageable) meta).setDamage(0);
            }
            it.setItemMeta(meta);
        }
        markShopItem(it);
        return tagMineRod(it);
    }

    /** 是否为矿场绑定工具（离开矿场寄存、进入矿场自动归还） */
    public boolean isBoundTool(ItemStack it) {
        if (it == null || it.getType().isAir()) return false;
        if (isMineRod(it)) return true;
        ItemMeta meta = it.getItemMeta();
        if (meta == null) return false;
        if (Byte.valueOf((byte) 1).equals(meta.getPersistentDataContainer().get(BOUND_KEY, PersistentDataType.BYTE))) return true;
        if (meta.hasLore() && meta.getLore().contains(BOUND_LORE)) return true;
        // 商店兑换的工具/装备一律绑定，旧标记物品同样禁止带出
        return isToolType(it.getType()) && isShopItem(it);
    }

    /** 给商店兑换工具打世界绑定标记（离开寄存、进入归还） */
    public ItemStack markBoundTool(ItemStack it) {
        if (it == null || it.getType().isAir()) return it;
        ItemMeta meta = it.getItemMeta();
        if (meta == null) return it;
        meta.getPersistentDataContainer().set(BOUND_KEY, PersistentDataType.BYTE, (byte) 1);
        List<String> lore = meta.hasLore() ? new ArrayList<>(meta.getLore()) : new ArrayList<>();
        lore.removeIf(s -> s != null && (s.equals(BOUND_LORE) || s.contains("矿场商店兑换")));
        lore.add(BOUND_LORE);
        meta.setLore(lore);
        it.setItemMeta(meta);
        return it;
    }

    /** 离开矿场：收走所有矿场绑定工具并寄存，返回寄存件数 */
    public int stashBoundTools(Player p) {
        UUID id = p.getUniqueId();
        List<ItemStack> stash = boundStash.computeIfAbsent(id, k -> new ArrayList<>());
        PlayerInventory inv = p.getInventory();
        int count = 0;
        ItemStack[] contents = inv.getContents();
        for (int i = 0; i < contents.length; i++) {
            if (isBoundTool(contents[i])) {
                stash.add(contents[i].clone());
                inv.setItem(i, null);
                count++;
            }
        }
        ItemStack[] armor = inv.getArmorContents();
        for (int i = 0; i < armor.length; i++) {
            if (isBoundTool(armor[i])) {
                stash.add(armor[i].clone());
                armor[i] = null;
                count++;
            }
        }
        inv.setArmorContents(armor);
        ItemStack off = inv.getItemInOffHand();
        if (isBoundTool(off)) {
            stash.add(off.clone());
            inv.setItemInOffHand(null);
            count++;
        }
        if (count > 0) {
            plugin.persistShop();
            p.sendMessage(plugin.TAG + ChatColor.YELLOW + "矿场工具已寄存 " + count
                    + " 件（带出无法使用），再次进入矿场自动归还");
        }
        return count;
    }

    /** 进入矿场：自动归还寄存的矿场绑定工具 */
    public int restoreBoundTools(Player p) {
        List<ItemStack> stash = boundStash.remove(p.getUniqueId());
        if (stash == null || stash.isEmpty()) return 0;
        int restored = 0;
        for (ItemStack it : stash) {
            if (it == null || it.getType().isAir()) continue;
            Map<Integer, ItemStack> left = p.getInventory().addItem(it);
            if (left.isEmpty()) restored++;
            else p.getWorld().dropItemNaturally(p.getLocation(), left.values().iterator().next());
        }
        plugin.persistShop();
        if (restored > 0) p.sendMessage(plugin.TAG + ChatColor.GREEN + "已归还在矿场寄存的 "
                + restored + " 件工具");
        return restored;
    }

    /** 进入矿场：寄存来时背包任意物品与身上装备（含鞘翅），按原槽位保存，离开时原样归还 */
    public int stashOutsideInventory(Player p) {
        List<String> raw = outsideStash.computeIfAbsent(p.getUniqueId(), k -> new ArrayList<>());
        PlayerInventory inv = p.getInventory();
        int count = 0;
        for (int i = 0; i < 36; i++) {
            ItemStack it = inv.getItem(i);
            if (it == null || it.getType().isAir()) continue;
            raw.add(i + ":" + Base64.getEncoder().encodeToString(it.serializeAsBytes()));
            inv.setItem(i, null);
            count++;
        }
        ItemStack[] armor = inv.getArmorContents(); // [靴子, 护腿, 胸甲(鞘翅), 头盔]
        for (int i = 0; i < armor.length; i++) {
            ItemStack it = armor[i];
            if (it == null || it.getType().isAir()) continue;
            raw.add((36 + i) + ":" + Base64.getEncoder().encodeToString(it.serializeAsBytes()));
            armor[i] = null;
            count++;
        }
        inv.setArmorContents(armor);
        ItemStack off = inv.getItemInOffHand();
        if (off != null && !off.getType().isAir()) {
            raw.add("40:" + Base64.getEncoder().encodeToString(off.serializeAsBytes()));
            inv.setItemInOffHand(null);
            count++;
        }
        if (count > 0) {
            plugin.persistShop();
            p.sendMessage(plugin.TAG + ChatColor.YELLOW + "进入矿场：来时背包 "
                    + count + " 件物品（含装备/鞘翅）已寄存，离开矿场时原样归还");
        }
        return count;
    }

    /** 离开矿场：把进入时寄存的背包物品与鞘翅按原槽位归还 */
    public int restoreOutsideInventory(Player p) {
        List<String> raw = outsideStash.remove(p.getUniqueId());
        if (raw == null || raw.isEmpty()) return 0;
        PlayerInventory inv = p.getInventory();
        int restored = 0;
        for (String entry : raw) {
            int sep = entry.indexOf(':');
            if (sep < 0) continue;
            int slot;
            ItemStack it;
            try {
                slot = Integer.parseInt(entry.substring(0, sep));
                it = ItemStack.deserializeBytes(Base64.getDecoder().decode(entry.substring(sep + 1)));
            } catch (Exception ignored) { continue; }
            if (it == null || it.getType().isAir()) continue;
            boolean placed = false;
            if (slot >= 0 && slot < 36) {
                ItemStack cur = inv.getItem(slot);
                if (cur == null || cur.getType().isAir()) { inv.setItem(slot, it); placed = true; }
            } else if (slot >= 36 && slot < 40) {
                ItemStack[] armor = inv.getArmorContents();
                int ai = slot - 36;
                if (armor[ai] == null || armor[ai].getType().isAir()) {
                    armor[ai] = it; inv.setArmorContents(armor); placed = true;
                }
            } else if (slot == 40) {
                ItemStack cur = inv.getItemInOffHand();
                if (cur == null || cur.getType().isAir()) { inv.setItemInOffHand(it); placed = true; }
            }
            if (!placed) {
                Map<Integer, ItemStack> left = inv.addItem(it);
                if (left.isEmpty()) placed = true;
                else p.getWorld().dropItemNaturally(p.getLocation(), left.values().iterator().next());
            }
            if (placed) restored++;
        }
        plugin.persistShop();
        if (restored > 0) p.sendMessage(plugin.TAG + ChatColor.GREEN + "已归还进入矿场时寄存的 "
                + restored + " 件物品与鞘翅");
        return restored;
    }

    /** 外部世界带入的物品（含 Gambler 道具）打隐藏标记，离开时原样带走 */
    public boolean isOutsideItem(ItemStack it) {
        if (it == null || it.getType().isAir()) return false;
        ItemMeta meta = it.getItemMeta();
        if (meta == null) return false;
        return Byte.valueOf((byte) 1).equals(meta.getPersistentDataContainer().get(OUTSIDE_KEY, PersistentDataType.BYTE));
    }

    public ItemStack markOutsideItem(ItemStack it) {
        if (it == null || it.getType().isAir() || isShopItem(it)) return it;
        ItemMeta meta = it.getItemMeta();
        if (meta == null) return it;
        if (isOutsideItem(it)) return it;
        meta.getPersistentDataContainer().set(OUTSIDE_KEY, PersistentDataType.BYTE, (byte) 1);
        it.setItemMeta(meta);
        return it;
    }

    /** 进入矿场世界瞬间，给随身外部物品打标，与其他世界完全隔离 */
    public void markInventoryOnEnter(Player p) {
        if (!keepOutsideItems) return;
        PlayerInventory inv = p.getInventory();
        for (ItemStack it : inv.getContents()) markOutsideItem(it);
        for (ItemStack it : inv.getArmorContents()) markOutsideItem(it);
        markOutsideItem(inv.getItemInOffHand());
    }

    private boolean canKeepOnLeave(ItemStack it) {
        if (isCatchItem(it)) return false; // 渔获仅限矿场内部流通，离场清空
        return isShopItem(it) || (keepOutsideItems && isOutsideItem(it));
    }

    /** 离开矿场时清空矿内获得的普通物品，仅保留商店兑换物与外部带入物品 */
    public int stripNonShopItems(Player p) {
        int removed = 0;
        PlayerInventory inv = p.getInventory();
        ItemStack[] contents = inv.getContents();
        for (int i = 0; i < contents.length; i++) {
            ItemStack it = contents[i];
            if (it == null || it.getType().isAir() || canKeepOnLeave(it)) continue;
            inv.setItem(i, null);
            removed++;
        }
        ItemStack[] armor = inv.getArmorContents();
        for (int i = 0; i < armor.length; i++) {
            ItemStack it = armor[i];
            if (it == null || it.getType().isAir() || canKeepOnLeave(it)) continue;
            armor[i] = null;
            removed++;
        }
        inv.setArmorContents(armor);
        ItemStack off = inv.getItemInOffHand();
        if (off != null && !off.getType().isAir() && !canKeepOnLeave(off)) {
            inv.setItemInOffHand(null);
            removed++;
        }
        return removed;
    }

    private void defaults() {
        orePrices.clear();
        for (Material m : Mine.ALL_MINERALS) {
            double p;
            if (m == Material.COAL || m == Material.GOLD_NUGGET) p = 2;
            else if (m == Material.RAW_COPPER) p = 3;
            else if (m == Material.RAW_IRON) p = 4;
            else if (m == Material.REDSTONE || m == Material.GLOWSTONE_DUST) p = 5;
            else if (m == Material.RAW_GOLD || m == Material.LAPIS_LAZULI
                    || m == Material.QUARTZ || m == Material.AMETHYST_SHARD
                    || m == Material.OBSIDIAN) p = 6;
            else if (m == Material.AMETHYST_BLOCK || m == Material.CRYING_OBSIDIAN
                    || m == Material.COPPER_BLOCK) p = 8;
            else if (m == Material.DIAMOND || m == Material.EMERALD
                    || m == Material.IRON_BLOCK) p = 12;
            else if (m == Material.GOLD_BLOCK) p = 20;
            else if (m == Material.ANCIENT_DEBRIS) p = 25;
            else p = 50; // 钻石块 / 绿宝石块
            orePrices.put(m, p);
        }
        fillPrices.clear();
        fillPrices.put(Material.COBBLESTONE, 12.0);
        fillPrices.put(Material.STONE, 12.0);
        fillPrices.put(Material.DEEPSLATE, 14.0);
        fillPrices.put(Material.BASALT, 14.0);
        fillPrices.put(Material.NETHERRACK, 10.0);
        fillPrices.put(Material.TUFF, 10.0);
        fillPrices.put(Material.DIORITE, 10.0);
        fillPrices.put(Material.ANDESITE, 10.0);
        fillPrices.put(Material.GRANITE, 10.0);
        fillPrices.put(Material.CALCITE, 10.0);
        fillPrices.put(Material.DIRT, 8.0);
        fillPrices.put(Material.GRAVEL, 10.0);
        fillPrices.put(Material.SAND, 10.0);
        fillPrices.put(Material.SANDSTONE, 12.0);
        fishPrices.clear();
        fishPrices.put(Material.COD, 1.0);
        fishPrices.put(Material.SALMON, 1.5);
        fishPrices.put(Material.TROPICAL_FISH, 2.0);
        fishPrices.put(Material.PUFFERFISH, 2.0);
        fishPrices.put(Material.PRISMARINE_SHARD, 2.0);
        fishPrices.put(Material.RAW_IRON, 1.5);
        fishPrices.put(Material.LAPIS_LAZULI, 2.0);
        fishPrices.put(Material.QUARTZ, 2.0);
        fishPrices.put(Material.AMETHYST_SHARD, 2.0);
        fishPrices.put(Material.RAW_GOLD, 2.0);
        fishPrices.put(Material.NAME_TAG, 4.0);
        fishPrices.put(Material.SADDLE, 5.0);
        fishPrices.put(Material.NAUTILUS_SHELL, 5.0);
        fishPrices.put(Material.GOLDEN_APPLE, 6.0);
        fishPrices.put(Material.DIAMOND, 6.0);
        fishPrices.put(Material.EMERALD, 6.0);
        fishPrices.put(Material.TOTEM_OF_UNDYING, 10.0);
        fishPrices.put(Material.HEART_OF_THE_SEA, 12.0);
        fishPrices.put(Material.ENCHANTED_GOLDEN_APPLE, 15.0);
        fishPrices.put(Material.ELYTRA, 18.0);
        buildItems.clear();
        addBuild(Material.STONE, 64, 8);
        addBuild(Material.COBBLESTONE, 64, 6);
        addBuild(Material.DEEPSLATE, 64, 10);
        addBuild(Material.OAK_PLANKS, 64, 12);
        addBuild(Material.BRICKS, 32, 20);
        addBuild(Material.STONE_BRICKS, 32, 18);
        addBuild(Material.SANDSTONE, 32, 12);
        addBuild(Material.GLASS, 32, 15);
        addBuild(Material.QUARTZ_BLOCK, 16, 24);
        addBuild(Material.OBSIDIAN, 8, 30);
        addBuild(Material.GLOWSTONE, 16, 20);
        addBuild(Material.SEA_LANTERN, 8, 25);
        addBuild(Material.IRON_BLOCK, 4, 40);
        addBuild(Material.GOLD_BLOCK, 2, 60);
        addBuild(Material.TORCH, 64, 5);
        addBuild(Material.BREAD, 16, 8);
        addBuild(Material.COOKED_BEEF, 8, 12);
        addBuild(Material.IRON_INGOT, 8, 15);
        addBuild(Material.DIAMOND, 1, 25);
        addBuild(Material.EXPERIENCE_BOTTLE, 4, 20);
        addBuild(Material.ENDER_PEARL, 4, 18);

        toolItems.clear();
        addTool(Material.WOODEN_PICKAXE, 1, 10);
        addTool(Material.STONE_PICKAXE, 1, 20);
        addTool(Material.IRON_PICKAXE, 1, 45);
        addTool(Material.DIAMOND_PICKAXE, 1, 120);
        addTool(Material.NETHERITE_PICKAXE, 1, 300);
        addTool(Material.WOODEN_AXE, 1, 10);
        addTool(Material.STONE_AXE, 1, 20);
        addTool(Material.IRON_AXE, 1, 45);
        addTool(Material.DIAMOND_AXE, 1, 120);
        addTool(Material.WOODEN_SHOVEL, 1, 8);
        addTool(Material.STONE_SHOVEL, 1, 15);
        addTool(Material.IRON_SHOVEL, 1, 35);
        addTool(Material.DIAMOND_SHOVEL, 1, 90);
        addTool(Material.WOODEN_SWORD, 1, 10);
        addTool(Material.STONE_SWORD, 1, 20);
        addTool(Material.IRON_SWORD, 1, 45);
        addTool(Material.DIAMOND_SWORD, 1, 120);
        addTool(Material.NETHERITE_SWORD, 1, 300);
        addTool(Material.BOW, 1, 40);
        addTool(Material.CROSSBOW, 1, 90);
        addTool(Material.ARROW, 16, 12);
        addTool(Material.FLINT_AND_STEEL, 1, 30);
        addTool(Material.SHEARS, 1, 15);
        addTool(Material.BUCKET, 1, 20);
        addTool(Material.WATER_BUCKET, 1, 30);
        addTool(Material.FISHING_ROD, 1, MINE_ROD_PRICE);
        addTool(Material.SHIELD, 1, 45);
        addTool(Material.ELYTRA, 1, 400);
        addTool(Material.TOTEM_OF_UNDYING, 1, 300);
    }

    private void addBuild(Material block, int amount, double price) {
        if (block == null || !block.isItem()) return;
        buildItems.put(block, new BuildEntry(Math.max(1, amount), Math.max(0, price)));
    }

    private void addTool(Material tool, int amount, double price) {
        if (tool == null || !tool.isItem()) return;
        if (tool == Material.FISHING_ROD) price = MINE_ROD_PRICE; // 专属钓竿固定 1000 积分
        toolItems.put(tool, new BuildEntry(Math.max(1, amount), Math.max(0, price)));
    }

    public void load(ConfigurationSection s) {
        defaults();
        if (s == null) return;
        enabled = s.getBoolean("enabled", true);
        ConfigurationSection ps = s.getConfigurationSection("ore-prices");
        if (ps != null) {
            for (String key : ps.getKeys(false)) {
                Material m = Material.matchMaterial(key.toUpperCase(Locale.ROOT));
                if (m == null) continue;
                if (Mine.ALL_MINERALS.contains(m)) {
                    orePrices.put(m, ps.getDouble(key));
                }
            }
        }
        ConfigurationSection fp = s.getConfigurationSection("fill-prices");
        if (fp != null) {
            fillPrices.clear();
            for (String key : fp.getKeys(false)) {
                Material m = Material.matchMaterial(key.toUpperCase(Locale.ROOT));
                double price = fp.getDouble(key);
                if (m != null && m.isItem() && price > 0) fillPrices.put(m, price);
            }
        }
        ConfigurationSection fs = s.getConfigurationSection("fish-prices");
        if (fs != null) {
            for (String key : fs.getKeys(false)) {
                Material m = Material.matchMaterial(key.toUpperCase(Locale.ROOT));
                if (m != null && m.isItem()) fishPrices.put(m, fs.getDouble(key));
            }
        }
        ConfigurationSection bs = s.getConfigurationSection("build-shop");
        if (bs != null) {
            buildItems.clear();
            for (String key : bs.getKeys(false)) {
                Material block = Material.matchMaterial(key.toUpperCase(Locale.ROOT));
                if (block == null || !block.isItem()) continue;
                ConfigurationSection e = bs.getConfigurationSection(key);
                if (e == null) continue;
                buildItems.put(block, new BuildEntry(
                        Math.max(1, e.getInt("amount", 64)),
                        Math.max(0, e.getDouble("price", 20))));
            }
        }
        ConfigurationSection ts = s.getConfigurationSection("tool-shop");
        if (ts != null) {
            toolItems.clear();
            for (String key : ts.getKeys(false)) {
                Material tool = Material.matchMaterial(key.toUpperCase(Locale.ROOT));
                if (tool == null || !tool.isItem()) continue;
                ConfigurationSection e = ts.getConfigurationSection(key);
                if (e == null) continue;
                toolItems.put(tool, new BuildEntry(
                        Math.max(1, e.getInt("amount", 1)),
                        Math.max(0, e.getDouble("price", 30))));
            }
            // 矿场专属钓竿固定 1000 积分，禁止通过配置改价
            BuildEntry rod = toolItems.get(Material.FISHING_ROD);
            if (rod != null) rod.price = MINE_ROD_PRICE;
        }
        keepOutsideItems = s.getBoolean("keep-outside-items", true);
        welcomePoints = s.getDouble("welcome-points", 200);
        welcomeGiven.clear();
        ConfigurationSection ws = s.getConfigurationSection("welcome-given");
        if (ws != null) {
            for (String key : ws.getKeys(false)) {
                try { welcomeGiven.add(UUID.fromString(key)); } catch (Exception ignored) {}
            }
        }
        ConfigurationSection pts = s.getConfigurationSection("local-points");
        if (pts != null) {
            for (String key : pts.getKeys(false)) {
                try { localPoints.put(UUID.fromString(key), pts.getDouble(key)); } catch (Exception ignored) {}
            }
        }
        boundStash.clear();
        ConfigurationSection stashSec = s.getConfigurationSection("bound-stash");
        if (stashSec != null) {
            for (String key : stashSec.getKeys(false)) {
                List<String> raw = stashSec.getStringList(key);
                if (raw.isEmpty()) continue;
                List<ItemStack> items = new ArrayList<>();
                for (String b64 : raw) {
                    try { items.add(ItemStack.deserializeBytes(Base64.getDecoder().decode(b64))); }
                    catch (Exception ignored) {}
                }
                if (!items.isEmpty()) {
                    try { boundStash.put(UUID.fromString(key), items); } catch (Exception ignored) {}
                }
            }
        }
        outsideStash.clear();
        ConfigurationSection outSec = s.getConfigurationSection("outside-stash");
        if (outSec != null) {
            for (String key : outSec.getKeys(false)) {
                List<String> raw = outSec.getStringList(key);
                if (raw.isEmpty()) continue;
                try { outsideStash.put(UUID.fromString(key), new ArrayList<>(raw)); } catch (Exception ignored) {}
            }
        }
    }

    public void save(ConfigurationSection s) {
        s.set("enabled", enabled);
        s.set("ore-prices", null);
        for (Map.Entry<Material, Double> e : orePrices.entrySet()) {
            s.set("ore-prices." + e.getKey().name(), e.getValue());
        }
        s.set("fill-prices", null);
        for (Map.Entry<Material, Double> e : fillPrices.entrySet()) {
            s.set("fill-prices." + e.getKey().name(), e.getValue());
        }
        s.set("fish-prices", null);
        for (Map.Entry<Material, Double> e : fishPrices.entrySet()) {
            s.set("fish-prices." + e.getKey().name(), e.getValue());
        }
        s.set("build-shop", null);
        for (Map.Entry<Material, BuildEntry> e : buildItems.entrySet()) {
            String k = "build-shop." + e.getKey().name();
            s.set(k + ".amount", e.getValue().amount);
            s.set(k + ".price", e.getValue().price);
        }
        s.set("tool-shop", null);
        for (Map.Entry<Material, BuildEntry> e : toolItems.entrySet()) {
            String k = "tool-shop." + e.getKey().name();
            s.set(k + ".amount", e.getValue().amount);
            s.set(k + ".price", e.getValue().price);
        }
        s.set("keep-outside-items", keepOutsideItems);
        s.set("welcome-points", welcomePoints);
        s.set("welcome-given", null);
        for (UUID id : welcomeGiven) s.set("welcome-given." + id, true);
        s.set("local-points", null);
        for (Map.Entry<UUID, Double> e : localPoints.entrySet()) {
            s.set("local-points." + e.getKey(), e.getValue());
        }
        s.set("bound-stash", null);
        for (Map.Entry<UUID, List<ItemStack>> e : boundStash.entrySet()) {
            if (e.getValue() == null || e.getValue().isEmpty()) continue;
            List<String> raw = new ArrayList<>();
            for (ItemStack it : e.getValue()) {
                if (it == null || it.getType().isAir()) continue;
                raw.add(Base64.getEncoder().encodeToString(it.serializeAsBytes()));
            }
            if (!raw.isEmpty()) s.set("bound-stash." + e.getKey(), raw);
        }
        s.set("outside-stash", null);
        for (Map.Entry<UUID, List<String>> e : outsideStash.entrySet()) {
            if (e.getValue() == null || e.getValue().isEmpty()) continue;
            s.set("outside-stash." + e.getKey(), e.getValue());
        }
    }

    /** 首次进入虚空矿场赠送积分（每人仅一次，永久记录） */
    public void grantWelcome(Player p) {
        if (p == null || welcomePoints <= 0 || !welcomeGiven.add(p.getUniqueId())) return;
        addPoints(p, welcomePoints, "首次进入矿场赠送");
        p.sendMessage(plugin.TAG + ChatColor.GOLD + "✦ 欢迎来到随机矿场！首次进入赠送 "
                + ChatColor.GREEN + fmt(welcomePoints) + " 积分"
                + ChatColor.GRAY + "，可在中心工具商店兑换工具");
        plugin.persistShop();
    }

    // ==================== 商店方块坐标 ====================

    /** 矿场内部靠入口两侧：讲台 = 卖矿换积分，木桶 = 积分兑换（玩家站入口外一格草路即可点击） */
    public Location scorePos(Mine m) {
        World w = Bukkit.getWorld(m.world);
        if (w == null) return null;
        int[] g = plugin.voidWorld.gateOf(m);
        int tx = g[4] <= 1 ? 0 : -1;
        int tz = g[4] <= 1 ? -1 : 0;
        return new Location(w, g[0] + tx, VoidWorld.WALK_Y, g[1] + tz);
    }

    public Location buildPos(Mine m) {
        World w = Bukkit.getWorld(m.world);
        if (w == null) return null;
        int[] g = plugin.voidWorld.gateOf(m);
        int tx = g[4] <= 1 ? 0 : 1;
        int tz = g[4] <= 1 ? 1 : 0;
        return new Location(w, g[0] + tx, VoidWorld.WALK_Y, g[1] + tz);
    }

    /** 每档矿场入口木桶朝玩家侧前一格的机器人产出箱（站草路上即可直接打开） */
    public Location botChestPos(Mine m) {
        World w = Bukkit.getWorld(m.world);
        if (w == null) return null;
        Location barrel = buildPos(m);
        if (barrel == null) return null;
        int[] g = plugin.voidWorld.gateOf(m);
        return new Location(w, barrel.getBlockX() - g[2], VoidWorld.WALK_Y, barrel.getBlockZ() - g[3]);
    }

    public boolean isBotChest(Location l) {
        if (l == null || l.getWorld() == null || l.getBlock().getType() != BOT_CHEST) return false;
        for (Mine m : plugin.mines.values()) {
            Location c = botChestPos(m);
            if (c != null && c.getBlockX() == l.getBlockX() && c.getBlockY() == l.getBlockY()
                    && c.getBlockZ() == l.getBlockZ() && m.world.equals(l.getWorld().getName())) return true;
        }
        return false;
    }

    /** 在矿场内部入口两侧放置 6 档两座商店方块与机器人产出箱，并在中心放工具商店（重建虚空世界时调用） */
    public void placeShops(World w) {
        if (!enabled || w == null) return;
        for (Mine m : plugin.mines.values()) {
            Location a = scorePos(m), b = buildPos(m), c = botChestPos(m);
            if (a != null && worldNameMatches(w, a) && w.getBlockAt(a).getType() != SCORE_BLOCK)
                w.getBlockAt(a).setType(SCORE_BLOCK, false);
            if (b != null && worldNameMatches(w, b) && w.getBlockAt(b).getType() != BUILD_BLOCK)
                w.getBlockAt(b).setType(BUILD_BLOCK, false);
            if (c != null && worldNameMatches(w, c) && w.getBlockAt(c).getType() != BOT_CHEST)
                w.getBlockAt(c).setType(BOT_CHEST, false);
        }
        // 中心工具商店（CENTER_TOOL_SHOP 的 world 为 null，直接按坐标放置）
        w.getBlockAt(CENTER_TOOL_SHOP.getBlockX(), CENTER_TOOL_SHOP.getBlockY(),
                CENTER_TOOL_SHOP.getBlockZ()).setType(TOOL_BLOCK, false);
        // 中心工具升级台（返回按钮左侧铁砧，与工具商店对称）
        w.getBlockAt(CENTER_UPGRADE_BLOCK.getBlockX(), CENTER_UPGRADE_BLOCK.getBlockY(),
                CENTER_UPGRADE_BLOCK.getBlockZ()).setType(UPGRADE_BLOCK, false);
        // 中心钓鱼池塘旁渔获收购桶
        w.getBlockAt(CENTER_FISH_SHOP.getBlockX(), CENTER_FISH_SHOP.getBlockY(),
                CENTER_FISH_SHOP.getBlockZ()).setType(FISH_BLOCK, false);
    }

    private boolean worldNameMatches(World w, Location l) {
        return l.getWorld() != null && w.getName().equals(l.getWorld().getName());
    }

    /** 随矿场生成一起写入的商店方块 */
    public List<Mine.Cell> shopCells(Mine m) {
        List<Mine.Cell> out = new ArrayList<>();
        if (!enabled) return out;
        Location a = scorePos(m), b = buildPos(m), c = botChestPos(m);
        if (a != null) out.add(new Mine.Cell(a.getBlockX(), a.getBlockY(), a.getBlockZ(), SCORE_BLOCK, true));
        if (b != null) out.add(new Mine.Cell(b.getBlockX(), b.getBlockY(), b.getBlockZ(), BUILD_BLOCK, true));
        if (c != null) out.add(new Mine.Cell(c.getBlockX(), c.getBlockY(), c.getBlockZ(), BOT_CHEST, true));
        return out;
    }

    /** 返回该位置商店类型：score / build / tool / null */
    public String kindAt(Location loc) {
        if (!enabled || loc == null || loc.getWorld() == null) return null;
        Material t = loc.getBlock().getType();
        if (t == TOOL_BLOCK && loc.getBlockX() == CENTER_TOOL_SHOP.getBlockX()
                && loc.getBlockY() == CENTER_TOOL_SHOP.getBlockY()
                && loc.getBlockZ() == CENTER_TOOL_SHOP.getBlockZ()
                && plugin.voidWorld.worldName.equals(loc.getWorld().getName())) {
            return "tool";
        }
        if (t == UPGRADE_BLOCK && loc.getBlockX() == CENTER_UPGRADE_BLOCK.getBlockX()
                && loc.getBlockY() == CENTER_UPGRADE_BLOCK.getBlockY()
                && loc.getBlockZ() == CENTER_UPGRADE_BLOCK.getBlockZ()
                && plugin.voidWorld.worldName.equals(loc.getWorld().getName())) {
            return "upgrade";
        }
        if (t == FISH_BLOCK && loc.getBlockX() == CENTER_FISH_SHOP.getBlockX()
                && loc.getBlockY() == CENTER_FISH_SHOP.getBlockY()
                && loc.getBlockZ() == CENTER_FISH_SHOP.getBlockZ()
                && plugin.voidWorld.worldName.equals(loc.getWorld().getName())) {
            return "fish";
        }
        if (t != SCORE_BLOCK && t != BUILD_BLOCK) return null;
        for (Mine m : plugin.mines.values()) {
            if (!m.world.equals(loc.getWorld().getName())) continue;
            Location a = scorePos(m), b = buildPos(m);
            if (a != null && a.getBlockX() == loc.getBlockX() && a.getBlockY() == loc.getBlockY()
                    && a.getBlockZ() == loc.getBlockZ() && t == SCORE_BLOCK) return "score";
            if (b != null && b.getBlockX() == loc.getBlockX() && b.getBlockY() == loc.getBlockY()
                    && b.getBlockZ() == loc.getBlockZ() && t == BUILD_BLOCK) return "build";
        }
        return null;
    }

    // ==================== 积分（矿场完全独立，不与任何外部插件共享） ====================

    /** 积分仅在虚空矿场世界生效：外部世界与外部插件的积分在此世界一概无效 */
    private boolean inMineWorld(Player p) {
        return p != null && plugin.voidWorld.enabled
                && plugin.voidWorld.worldName.equals(p.getWorld().getName());
    }

    public double balance(Player p) {
        return inMineWorld(p) ? localPoints.getOrDefault(p.getUniqueId(), 0.0) : 0.0;
    }

    public void addPoints(Player p, double amount, String reason) {
        if (amount <= 0 || !inMineWorld(p)) return;
        localPoints.merge(p.getUniqueId(), amount, Double::sum);
        p.sendMessage(plugin.TAG + ChatColor.GREEN + "+" + fmt(amount) + " 矿场积分"
                + ChatColor.GRAY + "（" + reason + "，当前 " + fmt(balance(p)) + "）");
    }

    public boolean spendPoints(Player p, double amount) {
        if (amount <= 0) return true;
        if (!inMineWorld(p)) {
            p.sendMessage(plugin.TAG + ChatColor.RED + "矿场积分只在虚空矿场世界有效");
            return false;
        }
        double cur = localPoints.getOrDefault(p.getUniqueId(), 0.0);
        if (cur < amount) {
            p.sendMessage(plugin.TAG + ChatColor.RED + "矿场积分不足，需要 " + fmt(amount)
                    + " 积分，当前 " + fmt(cur));
            return false;
        }
        localPoints.put(p.getUniqueId(), cur - amount);
        return true;
    }

    public String fmt(double v) {
        return v == (long) v ? String.valueOf((long) v) : String.format(Locale.US, "%.1f", v);
    }

    // ==================== 事件 ====================

    @EventHandler
    public void onInteract(PlayerInteractEvent e) {
        if (!enabled || e.getAction() != Action.RIGHT_CLICK_BLOCK) return;
        Block b = e.getClickedBlock();
        if (b == null) return;
        Player p = e.getPlayer();
        if (plugin.hasSelection(p)) return;      // 选点模式优先
        if (plugin.isAdmin(p) && e.getItem() != null && e.getItem().getType() == plugin.adminTool) return; // 管理杖优先
        String kind = kindAt(b.getLocation());
        if (kind == null) return;
        e.setCancelled(true);
        if (kind.equals("tool")) { openTool(p); return; }
        if (kind.equals("upgrade")) { openUpgrade(p); return; }
        if (kind.equals("fish")) { openFish(p); return; }
        Mine m = plugin.mineAt(b.getLocation());
        if (m == null) return;
        if (kind.equals("score")) openScore(p, m);
        else openBuild(p, m);
    }

    @EventHandler
    public void onBreak(BlockBreakEvent e) {
        if (!enabled) return;
        if (kindAt(e.getBlock().getLocation()) != null) {
            e.setCancelled(true);
            e.getPlayer().sendMessage(plugin.TAG + ChatColor.RED + "矿场商店不可破坏");
        }
    }

    @EventHandler
    public void onClick(InventoryClickEvent e) {
        if (!(e.getWhoClicked() instanceof Player)) return;
        if (!(e.getView().getTopInventory().getHolder() instanceof ShopHolder)) return;
        e.setCancelled(true);
        Player p = (Player) e.getWhoClicked();
        ShopHolder h = (ShopHolder) e.getView().getTopInventory().getHolder();
        int slot = e.getRawSlot();
        if (slot >= 54 || e.getCurrentItem() == null) return;
        if (h.page.equals("guide")) {
            if (slot == 49) { openMenu(p); return; }
            return;
        }
        if (h.page.equals("upgrade")) {
            if (slot == 8) { p.closeInventory(); return; }
            if (slot == 6) { openTool(p); return; }
            if (slot == 22) { doUpgrade(p); openUpgrade(p); return; }
            return;
        }
        if (h.page.equals("rod-upgrade")) {
            if (slot == 8) { p.closeInventory(); return; }
            if (slot == 6) { openTool(p); return; }
            if (slot == 21) { doRodRepair(p); openUpgrade(p); return; }
            if (slot == 22) { doRodUpgrade(p); openUpgrade(p); return; }
            return;
        }
        if (h.page.equals("fish")) {
            if (slot == 8) { p.closeInventory(); return; }
            if (slot == 45) {
                int sold = sellFish(p);
                if (sold == 0) p.sendMessage(plugin.TAG + ChatColor.YELLOW + "背包里没有可出售的渔获");
                openFish(p);
                return;
            }
            Material fish = e.getCurrentItem().getType();
            Double base = fishPrices.get(fish);
            if (base == null) return;
            ItemStack sample = firstCatchOf(p, fish);
            if (sample == null) {
                p.sendMessage(plugin.TAG + ChatColor.RED + "背包里没有 " + MineFishing.cn(fish));
                return;
            }
            double price = bonusPrice(sample, base);
            if (!takeOneCatch(p, fish)) return;
            addPoints(p, price, "池塘出售 " + MineFishing.cn(fish)
                    + (rodBonus(sample) > 0 ? "（钓竿加成 +" + rodBonus(sample) + "%）" : ""));
            openFish(p);
            return;
        }
        if (h.page.equals("tool")) {
            if (slot == 8) { openMenu(p); return; }
            if (slot == 6) { openGuide(p); return; }
            if (slot == 5) { openUpgrade(p); return; }
            if (slot == 7) {
                if (!plugin.isAdmin(p)) p.sendMessage(plugin.TAG + ChatColor.RED + "需要 OP 权限管理工具商店");
                else openToolAdmin(p);
                return;
            }
            Material tool = e.getCurrentItem().getType();
            BuildEntry en = toolItems.get(tool);
            if (en == null) return;
            if (!spendPoints(p, en.price)) return;
            giveItems(p, tool, en.amount);
            p.sendMessage(plugin.TAG + ChatColor.GREEN + "兑换成功：消耗 " + fmt(en.price)
                    + " 积分 → 获得 " + Mine.cnName(tool) + " ×" + en.amount
                    + (tool == Material.FISHING_ROD
                    ? ChatColor.RED + "（矿场专属，带出世界后无法钓鱼）"
                    : ChatColor.YELLOW + "（矿场绑定，不可带出，离开寄存、进入归还）"));
            openTool(p);
            return;
        }
        if (h.page.equals("tool-admin")) {
            if (!plugin.isAdmin(p)) { p.sendMessage(plugin.TAG + ChatColor.RED + "需要 OP 权限管理工具商店"); return; }
            if (slot == 8) { openTool(p); return; }
            if (slot == 1) {
                ItemStack hand = p.getInventory().getItemInMainHand();
                if (hand == null || hand.getType().isAir()) {
                    p.sendMessage(plugin.TAG + ChatColor.YELLOW + "请先手持要上架的工具，再点击此按钮");
                    return;
                }
                Material hm = hand.getType();
                addTool(hm, 1, 30);
                plugin.persistShop();
                p.sendMessage(plugin.TAG + ChatColor.GREEN + "已上架 " + Mine.cnName(hm)
                        + " ×1（30 积分），可用 /rmine shop tool set 调整数量与积分");
                openToolAdmin(p);
                return;
            }
            Material tool = e.getCurrentItem().getType();
            BuildEntry en = toolItems.get(tool);
            if (en == null) return;
            if (e.isRightClick()) {
                if (tool == Material.FISHING_ROD) {
                    p.sendMessage(plugin.TAG + ChatColor.RED + "矿场专属钓竿为必备商品，不可下架");
                    return;
                }
                toolItems.remove(tool);
                p.sendMessage(plugin.TAG + ChatColor.YELLOW + "已下架工具: " + Mine.cnName(tool));
            } else {
                en.amount += 1;
                p.sendMessage(plugin.TAG + ChatColor.GREEN + Mine.cnName(tool) + " 每次兑换数量 → " + en.amount);
            }
            plugin.persistShop();
            openToolAdmin(p);
            return;
        }
        Mine m = plugin.mines.get(h.mineId);
        if (m == null) return;

        if (h.page.equals("score")) {
            if (slot == 8) { openMenu(p); return; }
            if (slot == 6) { openGuide(p); return; }
            if (slot == 45) {
                int sold = sellAll(p, m);
                if (sold == 0) p.sendMessage(plugin.TAG + ChatColor.YELLOW + "背包里没有可兑换的矿物 / 渔获 / 填充物");
                else p.sendMessage(plugin.TAG + ChatColor.GREEN + "已出售 " + sold + " 个矿物 / 渔获 / 填充物");
                openScore(p, m);
                return;
            }
            if (e.getCurrentItem() == null) return;
            Material clicked = e.getCurrentItem().getType();
            if (fillPrices.containsKey(clicked)) {
                sellFillOne(p, clicked);
                openScore(p, m);
                return;
            }
            Material ore = Mine.toMineral(clicked);
            if (ore == null || !orePrices.containsKey(ore)) return;
            if (!takeOne(p, clicked)) {
                p.sendMessage(plugin.TAG + ChatColor.RED + "背包里没有 " + Mine.cnName(clicked));
                return;
            }
            double price = orePrices.get(ore);
            addPoints(p, price, "矿场出售 " + Mine.cnName(clicked));
            openScore(p, m);
            return;
        }
        if (h.page.equals("build")) {
            if (slot == 5) { plugin.bots.openShop(p, m); return; }
            if (slot == 8) { openMenu(p); return; }
            if (slot == 6) { openGuide(p); return; }
            if (slot == 7) {
                if (!plugin.isAdmin(p)) p.sendMessage(plugin.TAG + ChatColor.RED + "需要 OP 权限管理兑换物品");
                else openBuildAdmin(p, m);
                return;
            }
            Material block = e.getCurrentItem().getType();
            BuildEntry en = buildItems.get(block);
            if (en == null) return;
            if (!spendPoints(p, en.price)) return;
            giveItems(p, block, en.amount);
            p.sendMessage(plugin.TAG + ChatColor.GREEN + "兑换成功：消耗 " + fmt(en.price)
                    + " 积分 → 获得 " + Mine.cnName(block) + " ×" + en.amount);
            openBuild(p, m);
            return;
        }
        if (!plugin.isAdmin(p)) { p.sendMessage(plugin.TAG + ChatColor.RED + "需要 OP 权限"); return; }

        if (h.page.equals("build-admin")) {
            if (slot == 8) { openBuild(p, m); return; }
            if (slot == 1) {
                ItemStack hand = p.getInventory().getItemInMainHand();
                if (hand == null || hand.getType().isAir()) {
                    p.sendMessage(plugin.TAG + ChatColor.YELLOW + "请先手持要加入兑换的物品，再点击此按钮");
                    return;
                }
                Material hm = hand.getType();
                addBuild(hm, Math.max(1, hand.getAmount()), 20);
                plugin.persistShop();
                p.sendMessage(plugin.TAG + ChatColor.GREEN + "已添加 " + Mine.cnName(hm)
                        + " ×" + Math.max(1, hand.getAmount()) + "（20 积分）");
                openBuildAdmin(p, m);
                return;
            }
            if (slot == 3) { openBuildAdd(p, m, 0); return; }
            Material block = e.getCurrentItem().getType();
            BuildEntry en = buildItems.get(block);
            if (en == null) return;
            if (e.isRightClick()) {
                buildItems.remove(block);
                p.sendMessage(plugin.TAG + ChatColor.YELLOW + "已移除兑换物品: " + Mine.cnName(block));
            } else {
                en.amount += 16;
                p.sendMessage(plugin.TAG + ChatColor.GREEN + Mine.cnName(block) + " 每次兑换数量 → " + en.amount);
            }
            plugin.persistShop();
            openBuildAdmin(p, m);
            return;
        }
        if (h.page.equals("build-add")) {
            if (slot == 8) { openBuildAdmin(p, m); return; }
            Material block = e.getCurrentItem().getType();
            boolean catalog = false;
            for (Material c : BUILD_CATALOG) if (c == block) { catalog = true; break; }
            if (!catalog) return;
            addBuild(block, 64, 20);
            plugin.persistShop();
            p.sendMessage(plugin.TAG + ChatColor.GREEN + "已添加兑换物品 " + Mine.cnName(block)
                    + " ×64（20 积分），可用 /rmine shop build set 调整数量与积分价格");
            openBuildAdmin(p, m);
        }
    }

    private int sellAll(Player p, Mine m) {
        int sold = 0;
        double total = 0;
        Set<Material> done = new HashSet<>();
        for (Map.Entry<Material, Double> e : orePrices.entrySet()) {
            Material ore = e.getKey();
            done.add(ore);
            double[] r = takeAndValue(p, ore, e.getValue(), false);
            sold += (int) r[0];
            total += r[1];
        }
        // 池塘渔获按渔获价单独结算（与矿物同 material 时按渔获标记区分，钓竿加成生效）
        for (Map.Entry<Material, Double> e : fishPrices.entrySet()) {
            Material fish = e.getKey();
            double[] r = takeAndValue(p, fish, e.getValue(), true);
            sold += (int) r[0];
            total += r[1];
        }
        // 精准采集挖出的矿石方块：按对应矿物单价一起结算
        for (Material block : Mine.ALL_ORES) {
            Material ore = Mine.toMineral(block);
            if (ore == null || !orePrices.containsKey(ore)) continue;
            double[] r = takeAndValue(p, block, orePrices.get(ore), false);
            sold += (int) r[0];
            total += r[1];
        }
        // 6 档矿场填充方块按「每组 64 个」计价一起结算（不误收商店兑换/外部带入物品）
        for (Map.Entry<Material, Double> e : fillPrices.entrySet()) {
            double[] r = takeFillAndValue(p, e.getKey(), e.getValue());
            sold += (int) r[0];
            total += r[1];
        }
        if (total > 0) addPoints(p, total, "矿场批量出售 " + sold + " 个矿物/渔获/填充物");
        return sold;
    }

    /** 出售背包内某一种矿场填充方块（按每组 64 个计价，不误收商店兑换物） */
    private void sellFillOne(Player p, Material mat) {
        Double group = fillPrices.get(mat);
        if (group == null) return;
        double[] r = takeFillAndValue(p, mat, group);
        int n = (int) r[0];
        if (n == 0) {
            p.sendMessage(plugin.TAG + ChatColor.YELLOW + "背包里没有可出售的 " + Mine.cnName(mat));
            return;
        }
        addPoints(p, r[1], "矿场出售 " + Mine.cnName(mat) + " ×" + n);
        p.sendMessage(plugin.TAG + ChatColor.GREEN + "已出售 " + Mine.cnName(mat) + " ×" + n
                + ChatColor.GRAY + "（64 个 = " + fmt(group) + " 积分）→ "
                + ChatColor.GOLD + "+" + fmt(r[1]) + " 积分");
    }

    /** 仅移除矿内挖到的无标记填充方块，按 数量 / 64 × 每组价格 结算，返回 [件数, 总积分] */
    private double[] takeFillAndValue(Player p, Material mat, double groupPrice) {
        int n = 0;
        PlayerInventory inv = p.getInventory();
        ItemStack[] contents = inv.getContents();
        for (int i = 0; i < contents.length; i++) {
            ItemStack it = contents[i];
            if (it == null || it.getType() != mat || it.getAmount() <= 0) continue;
            if (isShopItem(it) || isOutsideItem(it) || isCatchItem(it)) continue;
            n += it.getAmount();
            inv.setItem(i, null);
        }
        double total = n * groupPrice / 64.0;
        return new double[]{n, total};
    }

    /** 矿场渔获：仅限矿场内出售/使用，离开世界直接清空，不可带出 */
    public boolean isCatchItem(ItemStack it) {
        if (it == null || it.getType().isAir()) return false;
        ItemMeta meta = it.getItemMeta();
        if (meta == null) return false;
        return Byte.valueOf((byte) 1).equals(meta.getPersistentDataContainer().get(CATCH_KEY, PersistentDataType.BYTE));
    }

    /** 池塘收购桶：一键出售背包内全部矿场渔获（只收带渔获标记的物品） */
    private int sellFish(Player p) {
        int sold = 0;
        double total = 0;
        for (Map.Entry<Material, Double> e : fishPrices.entrySet()) {
            double[] r = takeAndValue(p, e.getKey(), e.getValue(), true);
            sold += (int) r[0];
            total += r[1];
        }
        if (total > 0) addPoints(p, total, "池塘出售 " + sold + " 个渔获");
        return sold;
    }

    /** 逐件取出背包内指定物品，按钓竿升级加成结算；catchOnly=true 只收矿场渔获，false 只收矿物/方块，返回 [件数, 总积分] */
    private double[] takeAndValue(Player p, Material mat, double basePrice, boolean catchOnly) {
        int n = 0;
        double total = 0;
        for (ItemStack it : p.getInventory().getContents()) {
            if (it == null || it.getType() != mat || it.getAmount() <= 0) continue;
            if (isCatchItem(it) != catchOnly) continue;
            while (it.getAmount() > 0) {
                total += bonusPrice(it, basePrice);
                it.setAmount(it.getAmount() - 1);
                n++;
            }
        }
        return new double[]{n, total};
    }

    /** 钓竿专属升级带来的渔获售价加成（百分比，0 ~ 80） */
    public int rodBonus(ItemStack it) {
        if (it == null || it.getType().isAir()) return 0;
        ItemMeta meta = it.getItemMeta();
        if (meta == null) return 0;
        Integer v = meta.getPersistentDataContainer().get(ROD_BONUS_KEY, PersistentDataType.INTEGER);
        return v == null ? 0 : Math.max(0, Math.min(ROD_BONUS[MAX_ROD_LEVEL], v));
    }

    public double bonusPrice(ItemStack it, double base) {
        return base * (1.0 + rodBonus(it) / 100.0);
    }

    /** 找一件带渔获标记的指定物品 */
    private ItemStack firstCatchOf(Player p, Material mat) {
        for (ItemStack it : p.getInventory().getContents()) {
            if (it != null && it.getType() == mat && it.getAmount() > 0 && isCatchItem(it)) return it;
        }
        return null;
    }

    private boolean takeOneCatch(Player p, Material mat) {
        PlayerInventory inv = p.getInventory();
        for (int i = 0; i < inv.getContents().length; i++) {
            ItemStack it = inv.getContents()[i];
            if (it != null && it.getType() == mat && it.getAmount() > 0 && isCatchItem(it)) {
                it.setAmount(it.getAmount() - 1);
                inv.setItem(i, it.getAmount() > 0 ? it : null);
                return true;
            }
        }
        return false;
    }

    private boolean takeOne(Player p, Material mat) {
        for (ItemStack it : p.getInventory().getContents()) {
            if (it != null && it.getType() == mat && it.getAmount() > 0) {
                it.setAmount(it.getAmount() - 1);
                return true;
            }
        }
        return false;
    }

    private int count(Player p, Material mat) {
        int n = 0;
        for (ItemStack it : p.getInventory().getContents())
            if (it != null && it.getType() == mat) n += it.getAmount();
        return n;
    }

    /** 统计背包内带渔获标记的指定物品数量 */
    private int countCatch(Player p, Material mat) {
        int n = 0;
        for (ItemStack it : p.getInventory().getContents()) {
            if (it != null && it.getType() == mat && isCatchItem(it)) n += it.getAmount();
        }
        return n;
    }

    /** 统计背包内矿内挖到的无标记方块数量（排除商店兑换物与外部带入物） */
    private int countUnbound(Player p, Material mat) {
        int n = 0;
        for (ItemStack it : p.getInventory().getContents()) {
            if (it == null || it.getType() != mat) continue;
            if (isShopItem(it) || isOutsideItem(it) || isCatchItem(it)) continue;
            n += it.getAmount();
        }
        return n;
    }

    private void giveItems(Player p, Material mat, int amount) {
        ItemStack stack = new ItemStack(mat, amount);
        if (mat == Material.FISHING_ROD) markMineRod(stack);
        else markShopItem(stack);
        Map<Integer, ItemStack> left = p.getInventory().addItem(stack);
        if (!left.isEmpty()) {
            p.getWorld().dropItemNaturally(p.getLocation(), left.values().iterator().next());
            p.sendMessage(plugin.TAG + ChatColor.YELLOW + "背包已满，多余建材已掉在脚下");
        }
    }

    // ==================== GUI ====================

    private void border(Inventory inv) {
        ItemStack glass = item(Material.LIGHT_BLUE_STAINED_GLASS_PANE, " ");
        for (int i = 0; i < 54; i++) {
            int row = i / 9, col = i % 9;
            if (row == 0 || row == 5 || col == 0 || col == 8) inv.setItem(i, glass);
        }
    }

    private ItemStack item(Material m, String title, String... lore) {
        ItemStack it = new ItemStack(m == null ? Material.STONE : m);
        ItemMeta meta = it.getItemMeta();
        if (meta != null) {
            meta.setDisplayName(title);
            meta.setLore(Arrays.asList(lore));
            it.setItemMeta(meta);
        }
        return it;
    }

    private void openMenu(Player p) {
        p.closeInventory();
    }

    /** 游戏内「怎么获得」玩法说明页 */
    public void openGuide(Player p) {
        Inventory inv = Bukkit.createInventory(new ShopHolder("guide", 0), 54,
                ChatColor.AQUA + "✦ 怎么获得 · 随机矿场玩法说明");
        border(inv);
        inv.setItem(4, item(Material.BOOK, ChatColor.GOLD + "✦ 从进矿场到兑换物品",
                ChatColor.GRAY + "全部获取路径一览，手机端点选即可"));
        inv.setItem(19, item(Material.IRON_PICKAXE, ChatColor.AQUA + "1. 怎么进入矿场",
                ChatColor.WHITE + "输入 /rmine 打开总览菜单，轻点 1-6 档传送",
                ChatColor.GRAY + "或 /rmine tp <1-6>；/rmine back 返回原地",
                ChatColor.GREEN + "矿场在独立虚空世界 minevoid，站入口外一格草路挖"));
        inv.setItem(20, item(Material.DIAMOND_ORE, ChatColor.AQUA + "2. 怎么获得矿物",
                ChatColor.WHITE + "直接挖矿场里的矿物即可掉落",
                ChatColor.GRAY + "三种模式: 随机混合 / 指定单一 / 定时轮换",
                ChatColor.GRAY + "到点自动重新布矿，OP 也可 /rmine reset 立即刷新"));
        inv.setItem(21, item(Material.LECTERN, ChatColor.AQUA + "3. 怎么获得积分",
                ChatColor.WHITE + "矿场内部入口左侧「讲台」= 矿物换积分",
                ChatColor.GRAY + "点开后轻点矿物卖 1 个，或点「一键出售」",
                ChatColor.GRAY + "/rmine points 查看余额；矿场独立积分，不与其他世界共享"));
        inv.setItem(22, item(Material.BARREL, ChatColor.AQUA + "4. 怎么获得建筑/工具/其他物品",
                ChatColor.WHITE + "矿场内部入口右侧「木桶」= 积分换建材/物品",
                ChatColor.WHITE + "中心金块按钮旁「锻造台」= 积分换工具",
                ChatColor.GRAY + "镐/斧/铲/剑/弓/桶/鞘翅等都能换，兑换工具绑定矿场不可带出",
                ChatColor.GREEN + "首次进入矿场赠送 " + fmt(welcomePoints) + " 积分"));
        inv.setItem(23, item(Material.GOLD_INGOT, ChatColor.AQUA + "5. 积分还能怎么赚",
                ChatColor.GRAY + "矿场积分为独立存档，与 GamblerPaper 钱包互不共享",
                ChatColor.GRAY + "挖矿 → 讲台卖矿 → 木桶/锻造台兑换，自成一整套循环",
                ChatColor.GREEN + "中心池塘钓鱼 → 收购桶卖渔获，也能赚积分"));
        inv.setItem(24, item(Material.STICK, ChatColor.GOLD + "6. OP 怎么获得管理杖",
                ChatColor.WHITE + "OP 输入 /rmine wand 领取木棍管理杖",
                ChatColor.GRAY + "点非矿场方块 → 选 1-6 档 → 点一格或框选生成",
                ChatColor.GRAY + "点矿场方块 → 打开该档管理面板"));
        inv.setItem(30, item(Material.HOPPER, ChatColor.GOLD + "7. OP 怎么改价格 / 上架物品",
                ChatColor.WHITE + "点木桶商店 → 「OP 管理兑换物品」",
                ChatColor.GRAY + "手持任意物品点「添加手持物品」默认 20 积分",
                ChatColor.GRAY + "轻点物品 +16 数量，长按删除",
                ChatColor.YELLOW + "/rmine shop build set <物品> <数量> <积分>",
                ChatColor.YELLOW + "/rmine shop tool set <工具> <数量> <积分>"));
        inv.setItem(31, item(Material.EMERALD, ChatColor.GOLD + "8. OP 改矿物售价 / 查清单",
                ChatColor.YELLOW + "/rmine shop score <矿物> <积分>",
                ChatColor.YELLOW + "/rmine shop list   查看两座商店全部清单",
                ChatColor.YELLOW + "/rmine shop check  查看 6 档商店坐标"));
        inv.setItem(25, item(Material.STONE_BUTTON, ChatColor.AQUA + "10. 虚空世界 · 进出物品规则",
                ChatColor.WHITE + "独立虚空世界 minevoid，有世界边界",
                ChatColor.GRAY + "中心整片草方块平台，6 条草路两侧有玻璃护栏，停在入口外一格",
                ChatColor.GRAY + "矿体从草平台向上堆起，人站矿场外一格草路挖；禁怪",
                ChatColor.GRAY + "两座商店在矿场内部入口两侧；6 条草路中间显示刷新倒计时",
                ChatColor.GRAY + "中心金块上的按钮点击返回主世界，旁边锻造台是工具商店",
                ChatColor.RED + "非管理员只能在 1-6 档矿场范围内挖掘/放置，范围外结构受保护",
                ChatColor.GREEN + "进入矿场: 来时背包任意物品与鞘翅寄存，出世界原样归还",
                ChatColor.YELLOW + "离开矿场: 商店工具寄存，矿内普通物品清空，归还来时背包与鞘翅",
                ChatColor.GRAY + "积分与钱包完全独立，不与 GamblerPaper 等插件共享"));
        inv.setItem(33, item(MineBot.BOT_BLOCK, ChatColor.AQUA + "11. 矿场机器人（1-8 级）",
                ChatColor.WHITE + "木桶商店 →「矿场机器人」或 /rmine bot [1-6]",
                ChatColor.GRAY + "只能放在 1-6 档矿场区域内（矿场外禁止放），自动挖所属矿场",
                ChatColor.GREEN + "Lv.1 只能挖石头/煤/铜/铁，升级才解锁钻石等稀有矿",
                ChatColor.YELLOW + "右键机器人: 领取积分 / 升级 / 收回；/rmine bots 查看"));
        inv.setItem(34, item(Material.FISHING_ROD, ChatColor.AQUA + "12. 中心钓鱼池塘 · 钓竿专属升级",
                ChatColor.WHITE + "中心平台东北侧有一方水池，手持钓竿抛竿即可钓鱼",
                ChatColor.GRAY + "钓到鱼 / 宝藏 / 稀有珍品，仅限矿场内出售，不可带出",
                ChatColor.GRAY + "池塘旁「炼药锅」= 渔获收购桶，点开一键卖渔获",
                ChatColor.GREEN + "讲台「一键出售」也会把渔获与矿物一起结算",
                ChatColor.YELLOW + "没钓竿可在中心工具商店用积分兑换（FISHING_ROD）",
                ChatColor.GOLD + "手持钓竿点中心「铁砧」→ 专属升级 Lv.1~Lv.6",
                ChatColor.GRAY + "咬钩更快 / 一次多钓 / 稀有加权 / 渔获售价最高 +80%",
                ChatColor.AQUA + "钓竿耐久上限 " + ROD_MAX_DURABILITY + " 点，每钓一次耗 1 点",
                ChatColor.GOLD + "耐久耗尽：铁砧花 " + fmt(ROD_REPAIR_PRICE) + " 积分修满，或升级自动修满"));
        inv.setItem(32, item(Material.COMPASS, ChatColor.AQUA + "9. 常用命令",
                ChatColor.YELLOW + "/rmine guide   打开本说明页",
                ChatColor.YELLOW + "/rmine help    查看全部命令",
                ChatColor.YELLOW + "/rmine info [1-6]  看尺寸/模式/重置倒计时"));
        inv.setItem(49, item(Material.ARROW, ChatColor.WHITE + "返回矿场总览"));
        p.openInventory(inv);
    }

    /** 矿物换积分商店 */
    public void openScore(Player p, Mine m) {
        Inventory inv = Bukkit.createInventory(new ShopHolder("score", m.id), 54,
                ChatColor.GOLD + "[" + m.id + "档] 矿物换积分");
        border(inv);
        inv.setItem(4, item(Material.GOLD_BLOCK, ChatColor.GREEN + "当前积分: " + fmt(balance(p)),
                ChatColor.GRAY + "矿场独立积分 · 与 GamblerPaper 钱包完全隔离",
                ChatColor.YELLOW + "怎么获得积分: 挖矿卖矿 / 卖填充物，或中心池塘钓鱼卖渔获",
                ChatColor.GRAY + "一键出售会同时结算背包里的矿物、渔获与矿场填充物"));
        inv.setItem(6, item(Material.BOOK, ChatColor.AQUA + "怎么获得 · 玩法说明",
                ChatColor.GRAY + "矿场 / 矿物 / 积分 / 物品 / 管理杖获取方式"));
        inv.setItem(45, item(Material.EMERALD_BLOCK, ChatColor.GREEN + "一键出售背包全部矿物 / 渔获 / 填充物",
                ChatColor.GRAY + "按下方单价结算，渔获不可带出矿场"));
        inv.setItem(8, item(Material.ARROW, ChatColor.WHITE + "关闭"));
        int i = 0;
        for (Map.Entry<Material, Double> e : orePrices.entrySet()) {
            if (i >= SLOTS.length) break;
            Material ore = e.getKey();
            inv.setItem(SLOTS[i++], item(ore, ChatColor.AQUA + Mine.cnName(ore),
                    ChatColor.GRAY + ore.name(),
                    ChatColor.GOLD + "单价: " + fmt(e.getValue()) + " 积分",
                    ChatColor.WHITE + "背包: " + count(p, ore) + " 个",
                    ChatColor.YELLOW + "点击出售 1 个"));
        }
        for (Map.Entry<Material, Double> e : fillPrices.entrySet()) {
            if (i >= SLOTS.length) break;
            Material fill = e.getKey();
            inv.setItem(SLOTS[i++], item(fill, ChatColor.AQUA + Mine.cnName(fill) + ChatColor.GRAY + "（矿场填充物）",
                    ChatColor.GOLD + "每组 64 个: " + fmt(e.getValue()) + " 积分",
                    ChatColor.WHITE + "背包: " + countUnbound(p, fill) + " 个",
                    ChatColor.YELLOW + "点击出售全部"));
        }
        p.openInventory(inv);
    }

    /** 积分换建筑材料商店 */
    public void openBuild(Player p, Mine m) {
        Inventory inv = Bukkit.createInventory(new ShopHolder("build", m.id), 54,
                ChatColor.AQUA + "[" + m.id + "档] 积分换物品 / 建筑材料");
        border(inv);
        inv.setItem(4, item(Material.BARREL, ChatColor.GREEN + "当前积分: " + fmt(balance(p)),
                ChatColor.GRAY + "积分来源: 左侧讲台卖矿 / 机器人收益",
                ChatColor.GRAY + "点击物品扣除积分并领取（OP 可增删与定价）"));
        inv.setItem(5, item(MineBot.BOT_BLOCK, ChatColor.GOLD + "✦ 矿场机器人 · 1-8 级",
                ChatColor.GRAY + "买下后放到矿场区域内自动挖矿",
                ChatColor.GREEN + "Lv.1 只能挖石头/煤/铜/铁，升级解锁稀有矿",
                ChatColor.YELLOW + "点击打开机器人商店"));
        inv.setItem(6, item(Material.BOOK, ChatColor.AQUA + "怎么获得 · 玩法说明",
                ChatColor.GRAY + "矿场 / 矿物 / 积分 / 物品 / 管理杖获取方式"));
        inv.setItem(7, item(Material.HOPPER, ChatColor.GOLD + "OP 管理兑换物品",
                ChatColor.GRAY + "添加/删除任意物品并定积分"));
        inv.setItem(8, item(Material.ARROW, ChatColor.WHITE + "关闭"));
        int i = 0;
        for (Map.Entry<Material, BuildEntry> e : buildItems.entrySet()) {
            if (i >= SLOTS.length) break;
            Material block = e.getKey();
            BuildEntry en = e.getValue();
            inv.setItem(SLOTS[i++], item(block, ChatColor.AQUA + Mine.cnName(block) + " ×" + en.amount,
                    ChatColor.GRAY + block.name(),
                    ChatColor.GOLD + "价格: " + fmt(en.price) + " 积分",
                    (balance(p) >= en.price ? ChatColor.GREEN + "● 积分足够" : ChatColor.RED + "○ 积分不足"),
                    ChatColor.YELLOW + "点击兑换"));
        }
        p.openInventory(inv);
    }

    /** 中心工具商店：积分兑换镐/斧/铲/剑/弓/桶等工具（兑换工具绑定矿场，不可带出） */
    public void openTool(Player p) {
        Inventory inv = Bukkit.createInventory(new ShopHolder("tool", 0), 54,
                ChatColor.AQUA + "✦ 中心工具商店 · 积分兑换工具");
        border(inv);
        inv.setItem(4, item(Material.SMITHING_TABLE, ChatColor.GREEN + "当前积分: " + fmt(balance(p)),
                ChatColor.GRAY + "首次进入矿场赠送 " + fmt(welcomePoints) + " 积分",
                ChatColor.YELLOW + "点击工具扣除积分并领取（绑定矿场，离开寄存、进入归还）"));
        inv.setItem(5, item(Material.ANVIL, ChatColor.GOLD + "工具升级台 · 强化手持工具",
                ChatColor.GRAY + "普通工具 Lv.1 ~ Lv.5（材质 + 附魔）",
                ChatColor.AQUA + "手持钓竿进入 1 ~ 6 级专属升级（咬钩/数量/稀有/售价）",
                ChatColor.YELLOW + "点击前往升级"));
        inv.setItem(6, item(Material.BOOK, ChatColor.AQUA + "怎么获得 · 玩法说明",
                ChatColor.GRAY + "矿场 / 矿物 / 积分 / 物品 / 管理杖获取方式"));
        inv.setItem(7, item(Material.HOPPER, ChatColor.GOLD + "OP 管理工具商店",
                ChatColor.GRAY + "添加/删除工具并定积分"));
        inv.setItem(8, item(Material.ARROW, ChatColor.WHITE + "关闭"));
        int i = 0;
        for (Map.Entry<Material, BuildEntry> e : toolItems.entrySet()) {
            if (i >= SLOTS.length) break;
            Material tool = e.getKey();
            BuildEntry en = e.getValue();
            inv.setItem(SLOTS[i++], item(tool, ChatColor.AQUA + Mine.cnName(tool)
                            + (en.amount > 1 ? " ×" + en.amount : ""),
                    ChatColor.GRAY + tool.name(),
                    ChatColor.GOLD + "价格: " + fmt(en.price) + " 积分",
                    (balance(p) >= en.price ? ChatColor.GREEN + "● 积分足够" : ChatColor.RED + "○ 积分不足"),
                    ChatColor.YELLOW + "点击兑换 · 绑定矿场不可带出"));
        }
        p.openInventory(inv);
    }

    /** OP 工具商店管理 */
    public void openToolAdmin(Player p) {
        Inventory inv = Bukkit.createInventory(new ShopHolder("tool-admin", 0), 54,
                ChatColor.GOLD + "✦ OP 管理工具商店");
        border(inv);
        ItemStack hand = p.getInventory().getItemInMainHand();
        inv.setItem(1, item(hand.getType().isItem() ? hand.getType() : Material.DIAMOND_PICKAXE,
                ChatColor.GREEN + "添加手持工具",
                ChatColor.GRAY + "手持任意工具点此上架（默认 ×1 / 30 积分）",
                ChatColor.GRAY + "精确设定: /rmine shop tool set <物品> <数量> <积分>"));
        inv.setItem(4, item(Material.HOPPER, ChatColor.GOLD + "当前 " + toolItems.size() + " 种可兑换工具",
                ChatColor.WHITE + "轻点 → 数量 +1",
                ChatColor.RED + "长按 → 下架",
                ChatColor.GRAY + "改积分: /rmine shop tool set"));
        inv.setItem(8, item(Material.ARROW, ChatColor.WHITE + "返回工具商店"));
        int i = 0;
        for (Map.Entry<Material, BuildEntry> e : toolItems.entrySet()) {
            if (i >= SLOTS.length) break;
            Material tool = e.getKey();
            BuildEntry en = e.getValue();
            inv.setItem(SLOTS[i++], item(tool, ChatColor.GOLD + Mine.cnName(tool) + " ×" + en.amount,
                    ChatColor.GOLD + "价格: " + fmt(en.price) + " 积分",
                    ChatColor.WHITE + "轻点 → 数量 +1",
                    ChatColor.RED + "长按 → 下架",
                    ChatColor.GRAY + "改积分: /rmine shop tool set"));
        }
        p.openInventory(inv);
    }

    /** 中心钓鱼池塘旁收购桶：查看渔获单价并一键出售换矿场积分 */
    public void openFish(Player p) {
        Inventory inv = Bukkit.createInventory(new ShopHolder("fish", 0), 54,
                ChatColor.AQUA + "✦ 中心池塘 · 渔获收购");
        border(inv);
        inv.setItem(4, item(Material.CAULDRON, ChatColor.GREEN + "当前积分: " + fmt(balance(p)),
                ChatColor.GRAY + "手持钓竿在中心池塘抛竿，钓到渔获后在此卖出",
                ChatColor.RED + "渔获仅限矿场内流通，离开世界自动清空",
                ChatColor.YELLOW + "矿场讲台也可一键出售矿物 + 填充物 + 渔获"));
        inv.setItem(45, item(Material.EMERALD_BLOCK, ChatColor.GREEN + "一键出售背包全部渔获",
                ChatColor.GRAY + "按下方单价结算"));
        inv.setItem(8, item(Material.ARROW, ChatColor.WHITE + "关闭"));
        int i = 0;
        for (Map.Entry<Material, Double> e : fishPrices.entrySet()) {
            if (i >= SLOTS.length) break;
            Material fish = e.getKey();
            inv.setItem(SLOTS[i++], item(fish, ChatColor.AQUA + "【渔获】" + MineFishing.cn(fish),
                    ChatColor.GRAY + fish.name(),
                    ChatColor.GOLD + "收购价: " + fmt(e.getValue()) + " 积分",
                    ChatColor.WHITE + "背包: " + countCatch(p, fish) + " 个",
                    ChatColor.YELLOW + "点击出售 1 个"));
        }
        p.openInventory(inv);
    }

    // ==================== 中心工具升级系统（手持工具 → 矿场积分逐级升级） ====================

    /** 中心工具升级台：手持钓竿走 1-6 级专属升级，其他工具走通用 1-5 级升级 */
    public void openUpgrade(Player p) {
        if (isFishingRod(p.getInventory().getItemInMainHand())) {
            openRodUpgrade(p);
            return;
        }
        Inventory inv = Bukkit.createInventory(new ShopHolder("upgrade", 0), 54,
                ChatColor.AQUA + "✦ 中心工具升级台 · 强化手持工具");
        border(inv);
        inv.setItem(4, item(Material.ANVIL, ChatColor.GREEN + "当前积分: " + fmt(balance(p)),
                ChatColor.GRAY + "手持工具点中央升级按钮，逐级提升材质与附魔",
                ChatColor.GRAY + "最高 Lv.5 神话 · 仅限矿场世界使用，带出自动寄存"));
        inv.setItem(6, item(Material.SMITHING_TABLE, ChatColor.AQUA + "返回工具商店",
                ChatColor.GRAY + "用积分兑换新工具"));
        inv.setItem(8, item(Material.ARROW, ChatColor.WHITE + "关闭"));

        ItemStack hand = p.getInventory().getItemInMainHand();
        int lv = upgradeLevel(hand);
        boolean valid = isUpgradable(hand);
        ItemStack display = (hand == null || hand.getType().isAir())
                ? item(Material.BARRIER, ChatColor.RED + "请手持要升级的工具",
                    ChatColor.GRAY + "镐 / 斧 / 铲 / 剑 / 弓等有耐久的工具")
                : hand.clone();
        ItemMeta dm = display.getItemMeta();
        if (dm != null) {
            List<String> lore = dm.hasLore() ? new ArrayList<>(dm.getLore()) : new ArrayList<>();
            lore.add(ChatColor.GOLD + "当前等级: Lv." + lv + " " + upgradeName(lv));
            if (valid && lv < MAX_UPGRADE_LEVEL) {
                lore.add(ChatColor.AQUA + "下一级: Lv." + (lv + 1) + " " + upgradeName(lv + 1));
                lore.add(ChatColor.YELLOW + "升级费用: " + fmt(upgradePrice(lv + 1)) + " 矿场积分");
            } else if (!valid) {
                lore.add(ChatColor.RED + "该物品不可升级");
            } else {
                lore.add(ChatColor.GREEN + "已达最高等级");
            }
            dm.setLore(lore);
            display.setItemMeta(dm);
        }
        inv.setItem(20, display);

        if (!valid) {
            inv.setItem(22, item(Material.BARRIER, ChatColor.RED + "请先手持工具",
                    ChatColor.GRAY + "镐 / 斧 / 铲 / 剑 / 弓 / 锄等可升级"));
        } else if (lv >= MAX_UPGRADE_LEVEL) {
            inv.setItem(22, item(Material.GOLD_BLOCK, ChatColor.GREEN + "已升到满级 Lv.5 神话",
                    ChatColor.GRAY + "无需继续升级"));
        } else {
            int next = lv + 1;
            double price = upgradePrice(next);
            inv.setItem(22, item(Material.ANVIL,
                    ChatColor.GOLD + "点击升级 → Lv." + next + " " + upgradeName(next),
                    ChatColor.GRAY + Mine.cnName(hand.getType()) + "  Lv." + lv + " → Lv." + next,
                    ChatColor.YELLOW + "消耗 " + fmt(price) + " 矿场积分",
                    (balance(p) >= price ? ChatColor.GREEN + "● 积分足够" : ChatColor.RED + "○ 积分不足"),
                    ChatColor.AQUA + "提升材质与附魔 · 升级工具仍绑定矿场不可带出"));
        }
        inv.setItem(24, item(Material.BOOK, ChatColor.AQUA + "升级说明",
                ChatColor.GRAY + "保留原工具类型与已有附魔，逐级强化",
                ChatColor.GRAY + "Lv.1 起升铁质，Lv.3 起钻石，Lv.5 下界合金",
                ChatColor.GRAY + "附魔随等级提升：效率 / 锋利 / 力量 / 耐久 / 幸运"));
        for (int i = 1; i <= MAX_UPGRADE_LEVEL; i++) {
            inv.setItem(29 + i, item(Material.EXPERIENCE_BOTTLE,
                    ChatColor.AQUA + "Lv." + i + " " + upgradeName(i),
                    ChatColor.GOLD + "升到本级: " + fmt(upgradePrice(i)) + " 积分",
                    ChatColor.GRAY + (i <= 2 ? "铁质 + 基础附魔" : i <= 4 ? "钻石质 + 强力附魔" : "下界合金质 + 满级附魔"),
                    (lv == i ? ChatColor.GREEN + "★ 当前等级" : ChatColor.GRAY + "目标等级")));
        }
        p.openInventory(inv);
    }

    /** 执行手持工具升级：扣矿场积分 → 提升材质与附魔 → 打升级与矿场绑定标记 */
    private void doUpgrade(Player p) {
        ItemStack hand = p.getInventory().getItemInMainHand();
        if (!isUpgradable(hand)) {
            p.sendMessage(plugin.TAG + ChatColor.RED + "请手持可升级的工具（镐 / 斧 / 铲 / 剑 / 弓等）");
            return;
        }
        if (!isBoundTool(hand)) {
            p.sendMessage(plugin.TAG + ChatColor.RED + "只能升级矿场商店兑换的工具，外部工具无法在此升级");
            return;
        }
        int lv = upgradeLevel(hand);
        if (lv >= MAX_UPGRADE_LEVEL) {
            p.sendMessage(plugin.TAG + ChatColor.YELLOW + "这件工具已经是满级 Lv.5 神话");
            return;
        }
        int next = lv + 1;
        double price = upgradePrice(next);
        if (!spendPoints(p, price)) return;

        ItemStack out = hand.clone();
        Material up = upgradedMaterial(out.getType(), next);
        if (up != null) out.setType(up);
        applyUpgradeEnchants(out, next);
        ItemMeta meta = out.getItemMeta();
        if (meta != null) {
            meta.getPersistentDataContainer().set(UPGRADE_KEY, PersistentDataType.INTEGER, next);
            meta.setDisplayName(ChatColor.AQUA + "矿场升级 · " + upgradeName(next) + " " + Mine.cnName(out.getType()));
            List<String> lore = meta.hasLore() ? new ArrayList<>(meta.getLore()) : new ArrayList<>();
            lore.removeIf(s -> s != null && (s.contains("[矿场升级") || s.contains("矿场商店兑换")));
            lore.add(ChatColor.GOLD + "[矿场升级 Lv." + next + "]");
            meta.setLore(lore);
            if (meta instanceof org.bukkit.inventory.meta.Damageable) {
                ((org.bukkit.inventory.meta.Damageable) meta).setDamage(0);
            }
            out.setItemMeta(meta);
        }
        markShopItem(out);
        markBoundTool(out); // 升级工具仍绑定矿场世界，离开寄存、进入归还
        p.getInventory().setItemInMainHand(out);
        p.sendMessage(plugin.TAG + ChatColor.GREEN + "升级成功：" + Mine.cnName(out.getType())
                + " → Lv." + next + " " + upgradeName(next)
                + ChatColor.GRAY + "（消耗 " + fmt(price) + " 积分，仅限矿场世界使用）");
    }

    public int upgradeLevel(ItemStack it) {
        if (it == null || it.getType().isAir()) return 0;
        ItemMeta meta = it.getItemMeta();
        if (meta == null) return 0;
        Integer v = meta.getPersistentDataContainer().get(UPGRADE_KEY, PersistentDataType.INTEGER);
        return v == null ? 0 : Math.max(0, Math.min(MAX_UPGRADE_LEVEL, v));
    }

    private static String upgradeName(int lv) {
        return UPGRADE_NAMES[Math.max(0, Math.min(MAX_UPGRADE_LEVEL, lv))];
    }

    private static double upgradePrice(int lv) {
        return UPGRADE_PRICES[Math.max(0, Math.min(MAX_UPGRADE_LEVEL, lv))];
    }

    /** 可升级工具：有耐久的工具/武器，不含护甲与方块 */
    private boolean isUpgradable(ItemStack it) {
        if (it == null || it.getType().isAir() || !it.getType().isItem()) return false;
        String n = it.getType().name();
        return n.contains("PICKAXE") || n.contains("AXE") || n.contains("SHOVEL")
                || n.contains("SWORD") || n.contains("HOE") || n.contains("BOW")
                || n.contains("CROSSBOW") || n.contains("TRIDENT") || n.contains("MACE")
                || n.contains("SHEARS") || n.contains("FISHING_ROD") || n.contains("FLINT_AND_STEEL")
                || n.contains("BRUSH") || n.contains("SPYGLASS");
    }

    /** 按等级提升工具材质（木/石/金 → 铁 → 钻石 → 下界合金），不会降级已有材质 */
    private Material upgradedMaterial(Material t, int lv) {
        String suffix = null;
        for (String s : new String[]{"PICKAXE", "AXE", "SHOVEL", "SWORD", "HOE"}) {
            if (t.name().endsWith("_" + s)) { suffix = s; break; }
        }
        if (suffix == null) return null;
        String[] tiers = {"WOODEN", "STONE", "IRON", "GOLDEN", "DIAMOND", "NETHERITE"};
        int cur = -1;
        for (int i = 0; i < tiers.length; i++) if (t.name().startsWith(tiers[i] + "_")) { cur = i; break; }
        if (cur < 0) return null;
        int target = lv >= 5 ? 5 : (lv >= 3 ? 4 : (lv >= 1 ? 2 : cur));
        if (target <= cur) return null;
        return Material.matchMaterial(tiers[target] + "_" + suffix);
    }

    /** 按等级施加/提升附魔（保留原有附魔，不覆盖更高等级） */
    private void applyUpgradeEnchants(ItemStack it, int lv) {
        ItemMeta meta = it.getItemMeta();
        if (meta == null) return;
        String n = it.getType().name();
        int unbreaking = Math.min(3, (lv + 1) / 2);
        if (n.contains("SWORD") || n.contains("MACE") || n.contains("TRIDENT")) {
            meta.addEnchant(Enchantment.SHARPNESS, Math.min(5, lv), true);
            meta.addEnchant(Enchantment.UNBREAKING, unbreaking, true);
            if (lv >= 2) meta.addEnchant(Enchantment.LOOTING, Math.min(3, lv - 1), true);
        } else if (n.contains("BOW") || n.contains("CROSSBOW")) {
            meta.addEnchant(Enchantment.POWER, Math.min(5, lv), true);
            meta.addEnchant(Enchantment.UNBREAKING, unbreaking, true);
            if (lv >= 3) meta.addEnchant(Enchantment.INFINITY, 1, true);
            if (lv >= 4) meta.addEnchant(Enchantment.FLAME, 1, true);
        } else if (n.contains("PICKAXE") || n.contains("SHOVEL") || n.contains("AXE") || n.contains("HOE")) {
            meta.addEnchant(Enchantment.EFFICIENCY, Math.min(5, lv), true);
            meta.addEnchant(Enchantment.UNBREAKING, unbreaking, true);
            if (n.contains("PICKAXE") || n.contains("SHOVEL")) {
                meta.addEnchant(Enchantment.FORTUNE, Math.min(3, Math.max(1, lv - 1)), true);
            }
        } else {
            meta.addEnchant(Enchantment.UNBREAKING, unbreaking, true);
        }
        it.setItemMeta(meta);
    }

    // ==================== 钓竿专属升级（Lv.1 ~ Lv.6） ====================

    public static String rodName(int lv) {
        return ROD_NAMES[Math.max(0, Math.min(MAX_ROD_LEVEL, lv))];
    }

    public static double rodPrice(int lv) {
        return ROD_PRICES[Math.max(0, Math.min(MAX_ROD_LEVEL, lv))];
    }

    public static int rodBonusOfLevel(int lv) {
        return ROD_BONUS[Math.max(0, Math.min(MAX_ROD_LEVEL, lv))];
    }

    /** 咬钩延迟下限（tick），等级越高越快 */
    public static int rodMinTicks(int lv) {
        return ROD_MIN_TICKS[Math.max(0, Math.min(MAX_ROD_LEVEL, lv))];
    }

    /** 咬钩延迟上限（tick） */
    public static int rodMaxTicks(int lv) {
        return ROD_MAX_TICKS[Math.max(0, Math.min(MAX_ROD_LEVEL, lv))];
    }

    /** 稀有珍品权重倍率 */
    public static double rodRareMul(int lv) {
        return ROD_RARE[Math.max(0, Math.min(MAX_ROD_LEVEL, lv))];
    }

    /** 单次抛竿渔获件数区间 [最少, 最多] */
    public static int[] rodCountRange(int lv) {
        return ROD_COUNT[Math.max(0, Math.min(MAX_ROD_LEVEL, lv))];
    }

    public boolean isFishingRod(ItemStack it) {
        return it != null && it.getType() == Material.FISHING_ROD;
    }

    /** 读取钓竿专属等级（从 PDC 持久化标记读取） */
    public int rodLevel(ItemStack it) {
        if (!isFishingRod(it)) return 0;
        ItemMeta meta = it.getItemMeta();
        if (meta == null) return 0;
        Integer v = meta.getPersistentDataContainer().get(ROD_KEY, PersistentDataType.INTEGER);
        return v == null ? 0 : Math.max(0, Math.min(MAX_ROD_LEVEL, v));
    }

    /** 规范主手钓竿为 10 点耐久上限，保证界面显示与实际一致 */
    private ItemStack normalizeHandRod(Player p) {
        ItemStack hand = p.getInventory().getItemInMainHand();
        if (!isFishingRod(hand)) return hand;
        applyRodDurability(hand);
        p.getInventory().setItemInMainHand(hand);
        return hand;
    }

    /** 钓竿专属升级界面（手持钓竿时从工具升级台进入） */
    public void openRodUpgrade(Player p) {
        normalizeHandRod(p);
        Inventory inv = Bukkit.createInventory(new ShopHolder("rod-upgrade", 0), 54,
                ChatColor.AQUA + "✦ 钓竿专属升级 · Lv.1 ~ Lv.6");
        border(inv);
        inv.setItem(4, item(Material.FISHING_ROD, ChatColor.GREEN + "当前积分: " + fmt(balance(p)),
                ChatColor.GRAY + "手持矿场专属钓竿逐级强化：咬钩更快、一次多钓、稀有加权、渔获加价",
                ChatColor.GOLD + "最高 Lv.6 神话 · 仅限矿场世界使用，带出后无法钓鱼",
                ChatColor.AQUA + "钓竿耐久上限 " + ROD_MAX_DURABILITY + " 点，每钓一次消耗 1 点"));
        inv.setItem(6, item(Material.SMITHING_TABLE, ChatColor.AQUA + "返回工具商店",
                ChatColor.GRAY + "兑换矿场专属钓竿（" + fmt(MINE_ROD_PRICE) + " 积分）/ 其他工具"));
        inv.setItem(8, item(Material.ARROW, ChatColor.WHITE + "关闭"));

        ItemStack hand = p.getInventory().getItemInMainHand();
        int lv = rodLevel(hand);
        boolean valid = isFishingRod(hand);
        boolean mineRod = isMineRod(hand);
        ItemStack display = !valid
                ? item(Material.BARRIER, ChatColor.RED + "请手持矿场专属钓竿",
                    ChatColor.GRAY + "中心工具商店 " + fmt(MINE_ROD_PRICE) + " 积分兑换")
                : hand.clone();
        ItemMeta dm = display.getItemMeta();
        if (dm != null) {
            List<String> lore = dm.hasLore() ? new ArrayList<>(dm.getLore()) : new ArrayList<>();
            lore.removeIf(s -> s != null && (s.contains("[钓竿升级预览") || s.contains("[耐久]")));
            if (valid) {
                int max = rodMaxDurability(hand);
                int dmg = dm instanceof org.bukkit.inventory.meta.Damageable
                        ? ((org.bukkit.inventory.meta.Damageable) dm).getDamage() : 0;
                lore.add(ChatColor.GRAY + "[耐久] " + Math.max(0, max - dmg) + "/" + max
                        + (dmg >= max - 1 ? ChatColor.RED + "（已耗尽，需修复）" : ""));
            }
            lore.add(ChatColor.GOLD + "[钓竿升级预览] 当前 Lv." + lv + " " + rodName(lv));
            if (valid && lv < MAX_ROD_LEVEL) {
                int[] nextCnt = rodCountRange(lv + 1);
                lore.add(ChatColor.AQUA + "下一级: Lv." + (lv + 1) + " " + rodName(lv + 1));
                lore.add(ChatColor.YELLOW + "升级费用: " + fmt(rodPrice(lv + 1)) + " 矿场积分");
                lore.add(ChatColor.GRAY + "单次 " + nextCnt[0] + "~" + nextCnt[1] + " 件 · 稀有 ×"
                        + fmt(rodRareMul(lv + 1)) + " · 售价 +" + rodBonusOfLevel(lv + 1) + "%");
            } else if (!valid) {
                lore.add(ChatColor.RED + "需要矿场专属钓竿才可在此升级");
            } else if (!mineRod) {
                lore.add(ChatColor.RED + "外部钓竿不能在矿场使用，请兑换矿场专属钓竿");
            } else {
                lore.add(ChatColor.GREEN + "已达满级 Lv.6 神话");
            }
            dm.setLore(lore);
            display.setItemMeta(dm);
        }
        inv.setItem(20, display);

        // 耐久修复按钮（slot 21）
        if (valid && dm instanceof org.bukkit.inventory.meta.Damageable) {
            int dmg = ((org.bukkit.inventory.meta.Damageable) dm).getDamage();
            int max = rodMaxDurability(hand);
            if (dmg > 0) {
                inv.setItem(21, item(Material.EXPERIENCE_BOTTLE,
                        ChatColor.GREEN + "修复钓竿耐久（" + fmt(ROD_REPAIR_PRICE) + " 积分）",
                        ChatColor.GRAY + "当前耐久 " + Math.max(0, max - dmg) + "/" + max,
                        ChatColor.YELLOW + "点击修满耐久，保留等级与附魔"));
            } else {
                inv.setItem(21, item(Material.EXPERIENCE_BOTTLE, ChatColor.GRAY + "钓竿耐久完好",
                        ChatColor.GRAY + "每次钓鱼消耗 1 点耐久"));
            }
        } else {
            inv.setItem(21, item(Material.BARRIER, ChatColor.GRAY + "手持钓竿可修复耐久"));
        }

        if (!valid) {
            inv.setItem(22, item(Material.BARRIER, ChatColor.RED + "请先手持钓竿",
                    ChatColor.GRAY + "主手持钓竿即可升级专属属性"));
        } else if (lv >= MAX_ROD_LEVEL) {
            inv.setItem(22, item(Material.GOLD_BLOCK, ChatColor.GREEN + "已满级 Lv.6 神话钓竿",
                    ChatColor.GRAY + "必出稀有珍品 · 售价 +80%"));
        } else {
            int next = lv + 1;
            double price = rodPrice(next);
            int[] cnt = rodCountRange(next);
            inv.setItem(22, item(Material.ENCHANTED_BOOK,
                    ChatColor.GOLD + "点击升级 → Lv." + next + " " + rodName(next) + "钓竿",
                    ChatColor.GRAY + "咬钩 " + (rodMinTicks(next) / 20.0) + "~" + (rodMaxTicks(next) / 20.0) + " 秒",
                    ChatColor.AQUA + "单次 " + cnt[0] + "~" + cnt[1] + " 件渔获",
                    ChatColor.AQUA + "稀有加权 ×" + fmt(rodRareMul(next))
                            + (next == MAX_ROD_LEVEL ? " · 每竿必出珍品" : ""),
                    ChatColor.YELLOW + "渔获售价 +" + rodBonusOfLevel(next) + "%",
                    ChatColor.YELLOW + "消耗 " + fmt(price) + " 矿场积分",
                    (balance(p) >= price ? ChatColor.GREEN + "● 积分足够" : ChatColor.RED + "○ 积分不足"),
                    ChatColor.GRAY + "专属附魔：诱饵 / 海之眷顾 / 耐久 / 经验修补"));
        }
        inv.setItem(24, item(Material.BOOK, ChatColor.AQUA + "钓竿升级说明",
                ChatColor.GRAY + "只对中心池塘钓鱼生效，可在池塘旁收购桶卖渔获",
                ChatColor.GRAY + "等级越高：咬钩越快、一次钓得越多、越容易出珍品",
                ChatColor.GREEN + "带升级标记的钓竿钓到的渔获自带加价",
                ChatColor.YELLOW + "讲台一键出售也会按加价结算",
                ChatColor.AQUA + "耐久上限 " + ROD_MAX_DURABILITY + " 点，每钓一次消耗 1 点（耐久附魔可减免）",
                ChatColor.GOLD + "耐久耗尽：点左侧经验瓶花 " + fmt(ROD_REPAIR_PRICE) + " 积分修复，或升级自动修满"));
        for (int i = 1; i <= MAX_ROD_LEVEL; i++) {
            int[] cnt = rodCountRange(i);
            inv.setItem(28 + i, item(Material.FISHING_ROD,
                    ChatColor.AQUA + "Lv." + i + " " + rodName(i),
                    ChatColor.GRAY + "咬钩 " + (rodMinTicks(i) / 20.0) + "~" + (rodMaxTicks(i) / 20.0) + " 秒",
                    ChatColor.GRAY + "单次 " + cnt[0] + "~" + cnt[1] + " 件 · 稀有 ×" + fmt(rodRareMul(i)),
                    ChatColor.GOLD + "渔获售价 +" + rodBonusOfLevel(i) + "%"
                            + (i == MAX_ROD_LEVEL ? " · 必出珍品" : ""),
                    ChatColor.YELLOW + "升到本级: " + fmt(rodPrice(i)) + " 积分",
                    (lv == i ? ChatColor.GREEN + "★ 当前等级" : ChatColor.GRAY + "目标等级")));
        }
        p.openInventory(inv);
    }

    /** 执行钓竿专属升级：扣积分 → 写钓竿等级 → 施加专属附魔 → 保留矿场专属标记 */
    private void doRodUpgrade(Player p) {
        ItemStack hand = normalizeHandRod(p);
        if (!isFishingRod(hand)) {
            p.sendMessage(plugin.TAG + ChatColor.RED + "请手持矿场专属钓竿再点击升级");
            return;
        }
        if (!isMineRod(hand)) {
            p.sendMessage(plugin.TAG + ChatColor.RED + "外部带入的钓竿不能在矿场使用，请到中心工具商店兑换矿场专属钓竿");
            return;
        }
        int lv = rodLevel(hand);
        if (lv >= MAX_ROD_LEVEL) {
            p.sendMessage(plugin.TAG + ChatColor.YELLOW + "这根钓竿已是满级 Lv.6 神话");
            return;
        }
        int next = lv + 1;
        double price = rodPrice(next);
        if (!spendPoints(p, price)) return;

        ItemStack out = hand.clone();
        applyRodEnchants(out, next);
        ItemMeta meta = out.getItemMeta();
        if (meta != null) {
            meta.getPersistentDataContainer().set(ROD_KEY, PersistentDataType.INTEGER, next);
            meta.getPersistentDataContainer().set(ROD_BONUS_KEY, PersistentDataType.INTEGER, rodBonusOfLevel(next));
            meta.setDisplayName(ChatColor.AQUA + "【矿场钓竿 Lv." + next + "】" + rodName(next) + "钓竿");
            List<String> lore = meta.hasLore() ? new ArrayList<>(meta.getLore()) : new ArrayList<>();
            lore.removeIf(s -> s != null && (s.contains("[矿场钓竿 Lv.") || s.contains("[钓竿升级预览")
                    || s.contains("[矿场升级 Lv.") || s.equals(SHOP_LORE)));
            int[] cnt = rodCountRange(next);
            lore.add(ChatColor.GOLD + "[矿场钓竿 Lv." + next + "]");
            lore.add(ChatColor.AQUA + "咬钩加速 · 单次 " + cnt[0] + "~" + cnt[1] + " 件渔获");
            lore.add(ChatColor.AQUA + "稀有加权 ×" + fmt(rodRareMul(next))
                    + " · 渔获售价 +" + rodBonusOfLevel(next) + "%");
            meta.setLore(lore);
            if (meta instanceof org.bukkit.inventory.meta.Damageable) {
                ((org.bukkit.inventory.meta.Damageable) meta).setDamage(0);
            }
            out.setItemMeta(meta);
        }
        markShopItem(out);
        tagMineRod(out);
        p.getInventory().setItemInMainHand(out);
        p.sendMessage(plugin.TAG + ChatColor.GREEN + "钓竿升级成功：Lv." + lv + " → Lv." + next
                + " " + rodName(next) + "（消耗 " + fmt(price) + " 积分，仅限矿场世界使用）");
    }

    /** 修复手持钓竿耐久（保留等级、附魔与名称） */
    private void doRodRepair(Player p) {
        ItemStack hand = normalizeHandRod(p);
        if (!isFishingRod(hand)) {
            p.sendMessage(plugin.TAG + ChatColor.RED + "请手持矿场专属钓竿再点击修复");
            return;
        }
        if (!isMineRod(hand)) {
            p.sendMessage(plugin.TAG + ChatColor.RED + "只能修复矿场专属钓竿");
            return;
        }
        ItemMeta meta = hand.getItemMeta();
        if (!(meta instanceof org.bukkit.inventory.meta.Damageable)
                || ((org.bukkit.inventory.meta.Damageable) meta).getDamage() <= 0) {
            p.sendMessage(plugin.TAG + ChatColor.YELLOW + "这根钓竿耐久已满，无需修复");
            return;
        }
        if (!spendPoints(p, ROD_REPAIR_PRICE)) return;
        ((org.bukkit.inventory.meta.Damageable) meta).setDamage(0);
        hand.setItemMeta(meta);
        applyRodDurability(hand);
        p.getInventory().setItemInMainHand(hand);
        p.sendMessage(plugin.TAG + ChatColor.GREEN + "钓竿耐久已修满（消耗 " + fmt(ROD_REPAIR_PRICE) + " 积分）");
    }

    /** 钓竿专属附魔：诱饵 / 海之眷顾 / 耐久 / 经验修补，只升不降 */
    private void applyRodEnchants(ItemStack it, int lv) {
        ItemMeta meta = it.getItemMeta();
        if (meta == null) return;
        meta.addEnchant(Enchantment.LURE, Math.min(3, lv), true);
        if (lv >= 2) meta.addEnchant(Enchantment.LUCK_OF_THE_SEA, Math.min(3, lv - 1), true);
        meta.addEnchant(Enchantment.UNBREAKING, Math.min(3, (lv + 1) / 2), true);
        if (lv >= 5) meta.addEnchant(Enchantment.MENDING, 1, true);
        it.setItemMeta(meta);
    }

    /** OP 建材管理：轻点 +16 数量，长按删除 */
    public void openBuildAdmin(Player p, Mine m) {
        Inventory inv = Bukkit.createInventory(new ShopHolder("build-admin", m.id), 54,
                ChatColor.GOLD + "[" + m.id + "档] OP 管理兑换物品");
        border(inv);
        ItemStack hand = p.getInventory().getItemInMainHand();
        inv.setItem(1, item(hand.getType().isItem() ? hand.getType() : Material.DIAMOND_BLOCK,
                ChatColor.GREEN + "添加手持物品",
                ChatColor.GRAY + "手持任意物品点此直接加入（默认 20 积分）",
                ChatColor.GRAY + "也可点下方常用清单，或用 /rmine shop build set 精确设定"));
        inv.setItem(3, item(Material.CHEST, ChatColor.GREEN + "常用物品清单",
                ChatColor.GRAY + "点选快速添加建筑/食物/工具等"));
        inv.setItem(4, item(Material.HOPPER, ChatColor.GOLD + "当前 " + buildItems.size() + " 种可兑换物品",
                ChatColor.WHITE + "轻点物品 → 兑换数量 +16",
                ChatColor.YELLOW + "长按物品 → 删除该物品",
                ChatColor.GRAY + "定积分: /rmine shop build set <物品> <数量> <积分>"));
        inv.setItem(8, item(Material.ARROW, ChatColor.WHITE + "返回建材商店"));
        int i = 0;
        for (Map.Entry<Material, BuildEntry> e : buildItems.entrySet()) {
            if (i >= SLOTS.length) break;
            Material block = e.getKey();
            BuildEntry en = e.getValue();
            inv.setItem(SLOTS[i++], item(block, ChatColor.GOLD + Mine.cnName(block) + " ×" + en.amount,
                    ChatColor.GOLD + "价格: " + fmt(en.price) + " 积分",
                    ChatColor.WHITE + "轻点 → 数量 +16",
                    ChatColor.RED + "长按 → 删除",
                    ChatColor.GRAY + "改积分: /rmine shop build set"));
        }
        p.openInventory(inv);
    }

    /** OP 添加建材选单 */
    public void openBuildAdd(Player p, Mine m, int page) {
        Inventory inv = Bukkit.createInventory(new ShopHolder("build-add", m.id), 54,
                ChatColor.GOLD + "[" + m.id + "档] 添加兑换物品");
        border(inv);
        inv.setItem(4, item(Material.BARREL, ChatColor.GOLD + "点击添加（默认 64 个 ← 20 积分）",
                ChatColor.GRAY + "任意物品均可：/rmine shop build set <物品> <数量> <积分>",
                ChatColor.GRAY + "也可手持物品在管理页点「添加手持物品」"));
        inv.setItem(8, item(Material.ARROW, ChatColor.WHITE + "返回建材管理"));
        int i = 0;
        for (Material block : BUILD_CATALOG) {
            if (i >= SLOTS.length) break;
            inv.setItem(SLOTS[i++], item(block,
                    buildItems.containsKey(block) ? ChatColor.GREEN + "● " + Mine.cnName(block) : ChatColor.AQUA + Mine.cnName(block),
                    ChatColor.GRAY + block.name(),
                    ChatColor.YELLOW + "点击添加/重置为 64 个 ← 20 积分"));
        }
        p.openInventory(inv);
    }

    // ==================== 命令 ====================

    /** 解析任意物品材质（含非方块物品与中文名） */
    private Material parseAny(String raw) {
        if (raw == null) return null;
        String key = raw.trim().toUpperCase(Locale.ROOT).replace('-', '_').replace(' ', '_');
        Material m = Material.matchMaterial(key);
        if (m != null && !m.isLegacy()) return m;
        m = Mine.parseMaterial(raw, null);
        return (m != null && !m.isLegacy()) ? m : null;
    }

    public boolean command(CommandSender s, String[] a) {
        String sub = a.length >= 2 ? a[1].toLowerCase(Locale.ROOT) : "";
        if (sub.equals("score")) {
            if (a.length >= 4) {
                Material ore = Mine.parseMineral(a[2], null);
                if (ore == null || !orePrices.containsKey(ore)) {
                    s.sendMessage(plugin.TAG + ChatColor.RED + "未知矿物: " + a[2]); return true;
                }
                try {
                    double price = Double.parseDouble(a[3]);
                    if (price <= 0) orePrices.remove(ore);
                    else orePrices.put(ore, price);
                    plugin.persistShop();
                    s.sendMessage(plugin.TAG + ChatColor.GREEN + Mine.cnName(ore)
                            + (price <= 0 ? " 已从积分商店移除" : " 积分单价 → " + fmt(price)));
                } catch (NumberFormatException ex) {
                    s.sendMessage(plugin.TAG + ChatColor.RED + "不是有效数字: " + a[3]);
                }
                return true;
            }
            if (!(s instanceof Player)) { s.sendMessage("仅玩家可打开商店"); return true; }
            openScore((Player) s, plugin.mines.get(1));
            return true;
        }
        if (sub.equals("build")) {
            String op = a.length >= 3 ? a[2].toLowerCase(Locale.ROOT) : "";
            if (op.equals("add") || op.equals("set")) {
                if (a.length < 6) {
                    s.sendMessage(plugin.TAG + ChatColor.RED + "用法: /rmine shop build set <物品> <数量> <积分>");
                    return true;
                }
                Material block = parseAny(a[3]);
                if (block == null || !block.isItem()) { s.sendMessage(plugin.TAG + ChatColor.RED + "未知物品: " + a[3]); return true; }
                int amount = parseInt(s, a[4], 1, 1, 1728);
                if (amount < 0) return true;
                double price;
                try { price = Math.max(0, Double.parseDouble(a[5])); }
                catch (NumberFormatException ex) { s.sendMessage(plugin.TAG + ChatColor.RED + "不是有效积分: " + a[5]); return true; }
                addBuild(block, amount, price);
                plugin.persistShop();
                s.sendMessage(plugin.TAG + ChatColor.GREEN + "兑换物品 " + Mine.cnName(block) + " ×" + amount
                        + " → " + fmt(price) + " 积分");
                return true;
            }
            if (op.equals("remove") || op.equals("del")) {
                if (a.length < 4) { s.sendMessage(plugin.TAG + ChatColor.RED + "用法: /rmine shop build remove <物品>"); return true; }
                Material block = parseAny(a[3]);
                if (block == null || buildItems.remove(block) == null) {
                    s.sendMessage(plugin.TAG + ChatColor.RED + "未找到兑换物品: " + a[3]); return true;
                }
                plugin.persistShop();
                s.sendMessage(plugin.TAG + ChatColor.YELLOW + "已移除兑换物品: " + Mine.cnName(block));
                return true;
            }
            if (!(s instanceof Player)) { s.sendMessage("仅玩家可打开商店"); return true; }
            Player p = (Player) s;
            Mine m = plugin.mineAt(p.getLocation());
            if (m == null) m = plugin.mines.get(1);
            if (plugin.isAdmin(p) && op.equals("admin")) openBuildAdmin(p, m);
            else openBuild(p, m);
            return true;
        }
        if (sub.equals("tool")) {
            String op = a.length >= 3 ? a[2].toLowerCase(Locale.ROOT) : "";
            if (op.equals("set") || op.equals("add")) {
                if (a.length < 6) {
                    s.sendMessage(plugin.TAG + ChatColor.RED + "用法: /rmine shop tool set <工具> <数量> <积分>");
                    return true;
                }
                Material tool = parseAny(a[3]);
                if (tool == null || !tool.isItem()) { s.sendMessage(plugin.TAG + ChatColor.RED + "未知工具: " + a[3]); return true; }
                int amount = parseInt(s, a[4], 1, 1, 1728);
                if (amount < 0) return true;
                double price;
                try { price = Math.max(0, Double.parseDouble(a[5])); }
                catch (NumberFormatException ex) { s.sendMessage(plugin.TAG + ChatColor.RED + "不是有效积分: " + a[5]); return true; }
                addTool(tool, amount, price);
                plugin.persistShop();
                s.sendMessage(plugin.TAG + ChatColor.GREEN + "工具商店 " + Mine.cnName(tool) + " ×" + amount
                        + " → " + fmt(price) + " 积分");
                return true;
            }
            if (op.equals("remove") || op.equals("del")) {
                if (a.length < 4) { s.sendMessage(plugin.TAG + ChatColor.RED + "用法: /rmine shop tool remove <工具>"); return true; }
                Material tool = parseAny(a[3]);
                if (tool == null || toolItems.remove(tool) == null) {
                    s.sendMessage(plugin.TAG + ChatColor.RED + "未找到工具: " + a[3]); return true;
                }
                plugin.persistShop();
                s.sendMessage(plugin.TAG + ChatColor.YELLOW + "已下架工具: " + Mine.cnName(tool));
                return true;
            }
            if (!(s instanceof Player)) { s.sendMessage("仅玩家可打开工具商店"); return true; }
            if (plugin.isAdmin((Player) s) && op.equals("admin")) openToolAdmin((Player) s);
            else openTool((Player) s);
            return true;
        }
        if (sub.equals("upgrade")) {
            if (!(s instanceof Player)) { s.sendMessage("仅玩家可打开工具升级台"); return true; }
            if (a.length >= 3 && a[2].equalsIgnoreCase("rod")) openRodUpgrade((Player) s);
            else openUpgrade((Player) s);
            return true;
        }
        if (sub.equals("rod")) {
            if (!(s instanceof Player)) { s.sendMessage("仅玩家可打开钓竿升级台"); return true; }
            openRodUpgrade((Player) s);
            return true;
        }
        if (sub.equals("fill")) {
            String op = a.length >= 3 ? a[2].toLowerCase(Locale.ROOT) : "";
            if (op.equals("set") || op.equals("add")) {
                if (!plugin.isAdmin(s)) { s.sendMessage(plugin.TAG + ChatColor.RED + "需要 OP 权限改填充物价格"); return true; }
                if (a.length < 5) { s.sendMessage(plugin.TAG + ChatColor.RED + "用法: /rmine shop fill set <方块> <每组64个积分>"); return true; }
                Material block = Material.matchMaterial(a[3].toUpperCase(Locale.ROOT));
                if (block == null || !block.isItem()) { s.sendMessage(plugin.TAG + ChatColor.RED + "未知方块: " + a[3]); return true; }
                double price;
                try { price = Math.max(0, Double.parseDouble(a[4])); }
                catch (NumberFormatException ex) { s.sendMessage(plugin.TAG + ChatColor.RED + "不是有效积分: " + a[4]); return true; }
                if (price <= 0) fillPrices.remove(block);
                else fillPrices.put(block, price);
                plugin.persistShop();
                s.sendMessage(plugin.TAG + ChatColor.GREEN + "矿场填充物 " + Mine.cnName(block)
                        + (price <= 0 ? " 已移除" : " 每组 64 个 → " + fmt(price) + " 积分"));
                return true;
            }
            if (!(s instanceof Player)) { s.sendMessage("仅玩家可打开矿物收购商店"); return true; }
            openScore((Player) s, plugin.mines.get(1));
            return true;
        }
        if (sub.equals("fish")) {
            String op = a.length >= 3 ? a[2].toLowerCase(Locale.ROOT) : "";
            if (op.equals("set") || op.equals("add")) {
                if (!plugin.isAdmin(s)) { s.sendMessage(plugin.TAG + ChatColor.RED + "需要 OP 权限改渔获价格"); return true; }
                if (a.length < 5) { s.sendMessage(plugin.TAG + ChatColor.RED + "用法: /rmine shop fish set <渔获> <积分>"); return true; }
                Material fish = parseAny(a[3]);
                if (fish == null || !fish.isItem()) { s.sendMessage(plugin.TAG + ChatColor.RED + "未知渔获: " + a[3]); return true; }
                double price;
                try { price = Math.max(0, Double.parseDouble(a[4])); }
                catch (NumberFormatException ex) { s.sendMessage(plugin.TAG + ChatColor.RED + "不是有效积分: " + a[4]); return true; }
                fishPrices.put(fish, price);
                plugin.persistShop();
                s.sendMessage(plugin.TAG + ChatColor.GREEN + "渔获收购价 " + MineFishing.cn(fish) + " → " + fmt(price) + " 积分");
                return true;
            }
            if (!(s instanceof Player)) { s.sendMessage("仅玩家可打开渔获收购桶"); return true; }
            openFish((Player) s);
            return true;
        }
        if (sub.equals("check")) {
            for (Mine m : plugin.mines.values()) {
                Location pa = scorePos(m), pb = buildPos(m);
                s.sendMessage(plugin.TAG + ChatColor.AQUA + "[" + m.id + "档] "
                        + (pa == null ? "世界未加载" : "积分商店 " + pa.getBlockX() + "," + pa.getBlockY() + "," + pa.getBlockZ()
                            + " (" + pa.getBlock().getType() + ")")
                        + " | "
                        + (pb == null ? "世界未加载" : "建材商店 " + pb.getBlockX() + "," + pb.getBlockY() + "," + pb.getBlockZ()
                            + " (" + pb.getBlock().getType() + ")"));
            }
            s.sendMessage(plugin.TAG + ChatColor.GOLD + "中心工具商店 "
                    + CENTER_TOOL_SHOP.getBlockX() + "," + CENTER_TOOL_SHOP.getBlockY() + "," + CENTER_TOOL_SHOP.getBlockZ()
                    + " (" + TOOL_BLOCK + ") ｜ 工具升级台 "
                    + CENTER_UPGRADE_BLOCK.getBlockX() + "," + CENTER_UPGRADE_BLOCK.getBlockY() + "," + CENTER_UPGRADE_BLOCK.getBlockZ()
                    + " (" + UPGRADE_BLOCK + ") ｜ 池塘渔获收购桶 "
                    + CENTER_FISH_SHOP.getBlockX() + "," + CENTER_FISH_SHOP.getBlockY() + "," + CENTER_FISH_SHOP.getBlockZ()
                    + " (" + FISH_BLOCK + ")");
            return true;
        }
        if (sub.equals("list")) {
            s.sendMessage(plugin.TAG + ChatColor.GOLD + "=== 积分商店（矿物 → 积分）===");
            StringBuilder sb = new StringBuilder();
            for (Map.Entry<Material, Double> e : orePrices.entrySet()) {
                if (sb.length() > 0) sb.append(ChatColor.GRAY + ", ");
                sb.append(ChatColor.AQUA).append(Mine.cnName(e.getKey()))
                  .append(ChatColor.WHITE).append(":").append(fmt(e.getValue()));
            }
            s.sendMessage(sb.toString());
            s.sendMessage(plugin.TAG + ChatColor.AQUA + "=== 积分兑换商店（积分 → 物品）===");
            for (Map.Entry<Material, BuildEntry> e : buildItems.entrySet()) {
                BuildEntry en = e.getValue();
                s.sendMessage(ChatColor.GOLD + fmt(en.price) + " 积分" + ChatColor.GRAY + " → "
                        + ChatColor.AQUA + Mine.cnName(e.getKey()) + " ×" + en.amount);
            }
            s.sendMessage(plugin.TAG + ChatColor.AQUA + "=== 矿场填充物（每组 64 个 → 积分）===");
            StringBuilder fbsb = new StringBuilder();
            for (Map.Entry<Material, Double> e : fillPrices.entrySet()) {
                if (fbsb.length() > 0) fbsb.append(ChatColor.GRAY + ", ");
                fbsb.append(ChatColor.AQUA).append(Mine.cnName(e.getKey()))
                   .append(ChatColor.WHITE).append(":").append(fmt(e.getValue()));
            }
            s.sendMessage(fbsb.toString());
            s.sendMessage(plugin.TAG + ChatColor.AQUA + "=== 中心池塘渔获（渔获 → 积分）===");
            StringBuilder fsb = new StringBuilder();
            for (Map.Entry<Material, Double> e : fishPrices.entrySet()) {
                if (fsb.length() > 0) fsb.append(ChatColor.GRAY + ", ");
                fsb.append(ChatColor.AQUA).append(MineFishing.cn(e.getKey()))
                   .append(ChatColor.WHITE).append(":").append(fmt(e.getValue()));
            }
            s.sendMessage(fsb.toString());
            s.sendMessage(plugin.TAG + ChatColor.AQUA + "=== 中心工具商店（积分 → 工具）===");
            for (Map.Entry<Material, BuildEntry> e : toolItems.entrySet()) {
                BuildEntry en = e.getValue();
                s.sendMessage(ChatColor.GOLD + fmt(en.price) + " 积分" + ChatColor.GRAY + " → "
                        + ChatColor.AQUA + Mine.cnName(e.getKey()) + " ×" + en.amount);
            }
            return true;
        }
        s.sendMessage(plugin.TAG + ChatColor.YELLOW + "/rmine shop score [矿物 积分]  |  /rmine shop fill set <方块> <每组积分>  |  /rmine shop build set <物品> <数量> <积分>  |  /rmine shop tool set <工具> <数量> <积分>  |  /rmine shop fish [set 渔获 积分]  |  /rmine shop upgrade [rod]  |  /rmine shop rod  |  /rmine shop list");
        return true;
    }

    private int parseInt(CommandSender s, String raw, int def, int min, int max) {
        if (raw == null) return def;
        try {
            int v = Integer.parseInt(raw);
            if (v < min || v > max) {
                s.sendMessage(plugin.TAG + ChatColor.RED + "数值需在 " + min + " ~ " + max + " 之间");
                return -1;
            }
            return v;
        } catch (NumberFormatException ex) {
            s.sendMessage(plugin.TAG + ChatColor.RED + "不是有效数字: " + raw);
            return -1;
        }
    }

    public List<String> tab(String[] a) {
        List<String> out = new ArrayList<>();
        if (a.length == 2) out.addAll(Arrays.asList("score", "fill", "build", "tool", "upgrade", "rod", "fish", "list", "check"));
        else if (a.length == 3 && a[1].equalsIgnoreCase("upgrade")) out.add("rod");
        else if (a.length == 3 && (a[1].equalsIgnoreCase("build") || a[1].equalsIgnoreCase("tool") || a[1].equalsIgnoreCase("fill")))
            out.addAll(Arrays.asList("set", "add", "remove", "admin"));
        else if (a.length == 4 && (a[1].equalsIgnoreCase("build") || a[1].equalsIgnoreCase("score") || a[1].equalsIgnoreCase("tool") || a[1].equalsIgnoreCase("fill"))) {
            Collection<Material> mats = a[1].equalsIgnoreCase("score") ? Mine.ALL_MINERALS
                    : (a[1].equalsIgnoreCase("tool") ? toolItems.keySet()
                    : (a[1].equalsIgnoreCase("fill") ? fillPrices.keySet() : buildItems.keySet()));
            for (Material m : mats) out.add(m.name());
        }
        return out;
    }
}
