package me.limesugar.randommine;

import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.Entity;
import org.bukkit.entity.FishHook;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.player.PlayerFishEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.Damageable;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.UUID;

/**
 * 中心钓鱼池塘：只在 minevoid 虚空世界生效，抛竿入水后稳定产出「矿场渔获」，
 * 仅限矿场内流通（不可带出，离开世界直接清空），可在池塘旁收购桶或矿场讲台卖出换矿场积分。
 */
public class MineFishing implements Listener {

    private final RandomMinePaper plugin;
    private final Random rnd = new Random();
    /** 正在等待发奖的玩家（一次抛竿只发一次） */
    private final Map<UUID, Long> pending = new HashMap<>();
    /** 最近发放时间，避免原版 CAUGHT_FISH 与自定义奖励重复 */
    private final Map<UUID, Long> granted = new HashMap<>();
    /** 耐久耗尽提示节流 */
    private final Map<UUID, Long> wornHint = new HashMap<>();
    /** 非专属钓竿/跨世界提示节流 */
    private final Map<UUID, Long> rodHint = new HashMap<>();
    /** 两次发奖最小间隔（毫秒），避免基岩端重复触发/连点过快 */
    private static final long CATCH_COOLDOWN_MS = 1000L;
    /** 玩家当前是否处于池塘增益中（用于进出提示） */
    private final Map<UUID, Boolean> pondBuffActive = new HashMap<>();

    /** 分层渔获表：普通鱼获 / 水产宝藏 / 稀有珍品（钓竿等级只放大后两层权重） */
    private static final Material[] COMMON = {
            Material.COD, Material.COD, Material.COD,
            Material.SALMON, Material.SALMON,
            Material.TROPICAL_FISH, Material.TROPICAL_FISH,
            Material.PUFFERFISH,
            Material.PRISMARINE_SHARD, Material.PRISMARINE_SHARD,
            Material.RAW_IRON, Material.RAW_IRON,
            Material.LAPIS_LAZULI, Material.QUARTZ, Material.AMETHYST_SHARD,
            Material.RAW_GOLD, Material.RAW_GOLD
    };
    private static final Material[] TREASURE = {
            Material.NAME_TAG, Material.SADDLE,
            Material.NAUTILUS_SHELL, Material.GOLDEN_APPLE,
            Material.DIAMOND, Material.EMERALD
    };
    private static final Material[] RARE = {
            Material.TOTEM_OF_UNDYING, Material.HEART_OF_THE_SEA,
            Material.ENCHANTED_GOLDEN_APPLE, Material.ELYTRA
    };

    private static final Map<Material, String> CN = new HashMap<>();
    static {
        CN.put(Material.COD, "鳕鱼");
        CN.put(Material.SALMON, "鲑鱼");
        CN.put(Material.TROPICAL_FISH, "热带鱼");
        CN.put(Material.PUFFERFISH, "河豚");
        CN.put(Material.PRISMARINE_SHARD, "棱镜碎片");
        CN.put(Material.RAW_IRON, "粗铁");
        CN.put(Material.LAPIS_LAZULI, "青金石");
        CN.put(Material.QUARTZ, "石英");
        CN.put(Material.AMETHYST_SHARD, "紫水晶碎片");
        CN.put(Material.RAW_GOLD, "粗金");
        CN.put(Material.NAME_TAG, "命名牌");
        CN.put(Material.SADDLE, "鞍");
        CN.put(Material.NAUTILUS_SHELL, "鹦鹉螺壳");
        CN.put(Material.GOLDEN_APPLE, "金苹果");
        CN.put(Material.DIAMOND, "钻石");
        CN.put(Material.EMERALD, "绿宝石");
        CN.put(Material.TOTEM_OF_UNDYING, "不死图腾");
        CN.put(Material.HEART_OF_THE_SEA, "海洋之心");
        CN.put(Material.ENCHANTED_GOLDEN_APPLE, "附魔金苹果");
        CN.put(Material.ELYTRA, "鞘翅");
    }

    public MineFishing(RandomMinePaper plugin) {
        this.plugin = plugin;
    }

    /** 插件启用后启动：每 0.5 秒为池塘内玩家刷新水下呼吸与满血（覆盖静止/游泳/泡水玩家） */
    public void start() {
        Bukkit.getScheduler().runTaskTimer(plugin, () -> {
            if (!plugin.voidWorld.enabled) return;
            for (Player p : Bukkit.getOnlinePlayers()) {
                Location l = p.getLocation();
                if (l.getWorld() == null || !plugin.voidWorld.worldName.equals(l.getWorld().getName())) {
                    pondBuffActive.remove(p.getUniqueId());
                    continue;
                }
                boolean inPond = VoidWorld.inPondXZ(l.getBlockX(), l.getBlockZ());
                if (inPond) {
                    applyPondBuff(p);
                } else {
                    pondBuffActive.remove(p.getUniqueId());
                }
            }
        }, 10L, 10L);
    }

    /** 池塘自动增益：水下呼吸无限氧气 + 生命回满 */
    private void applyPondBuff(Player p) {
        // 10 秒时长、每 0.5 秒续一次：人在池内永不缺氧，离开后效果很快自然结束
        p.addPotionEffect(new PotionEffect(PotionEffectType.WATER_BREATHING, 200, 0, false, false, true));
        p.setRemainingAir(p.getMaximumAir());
        if (p.getHealth() < p.getMaxHealth()) p.setHealth(p.getMaxHealth());
        if (!Boolean.TRUE.equals(pondBuffActive.put(p.getUniqueId(), true))) {
            p.sendMessage(plugin.TAG + ChatColor.AQUA + "池塘祝福：水下呼吸自动补氧，生命已回满"
                    + ChatColor.GRAY + "（可自由潜泳，钓鱼照常出货）");
        }
    }

    public static String cn(Material m) {
        return CN.getOrDefault(m, m.name());
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onFish(PlayerFishEvent e) {
        Player p = e.getPlayer();
        if (!plugin.voidWorld.enabled) return;
        boolean inVoid = plugin.voidWorld.worldName.equals(p.getWorld().getName());
        ItemStack held = heldRod(p);
        boolean mineRod = plugin.shop.isMineRod(held);
        if (!inVoid && mineRod) {
            rejectRod(e, p, "矿场专属钓竿只能在矿场世界使用，带出后无法钓鱼");
            return;
        }
        if (!inVoid) return;
        if (!mineRod) {
            rejectRod(e, p, "矿场池塘只能使用矿场专属钓竿（中心工具商店 "
                    + plugin.shop.fmt(MineShop.MINE_ROD_PRICE) + " 积分兑换）");
            return;
        }
        UUID id = p.getUniqueId();
        long now = System.currentTimeMillis();
        PlayerFishEvent.State state = e.getState();

        // 抛竿（FISHING）统一走去重计时，不依赖浮漂是否仍然有效
        if (state == PlayerFishEvent.State.FISHING) {
            if (isNearPond(p)) {
                ItemStack rod = heldRod(p);
                if (rod != null) scheduleCatch(p, rod);
            }
            return;
        }

        // 咬钩（BITE / LURED）：立即兑现，衔接 Java 原版钓鱼流程
        if (state == PlayerFishEvent.State.BITE || state == PlayerFishEvent.State.LURED) {
            if (isNearPond(p) && now - granted.getOrDefault(id, 0L) >= CATCH_COOLDOWN_MS) {
                ItemStack rod = heldRod(p);
                if (rod != null) {
                    pending.remove(id);
                    granted.put(id, now);
                    FishHook hook = e.getHook();
                    if (hook != null && hook.isValid()) hook.remove();
                    giveCatch(p, plugin.shop.rodLevel(rod));
                }
            }
            return;
        }

        if (state == PlayerFishEvent.State.CAUGHT_FISH) {
            // 自定义奖励已发放：取消原版掉落，避免重复给鱼
            if (now - granted.getOrDefault(id, 0L) < 2500L) {
                e.setCancelled(true);
                return;
            }
            // 原版先咬钩（例如基岩端）：替换成矿场渔获
            Long start = pending.remove(id);
            ItemStack rod = heldRod(p);
            if ((start != null || isNearPond(p)) && rod != null) {
                granted.put(id, now);
                Entity caught = e.getCaught();
                if (caught != null) caught.remove();
                FishHook hook = e.getHook();
                if (hook != null && hook.isValid()) hook.remove();
                e.setCancelled(true);
                giveCatch(p, plugin.shop.rodLevel(rod));
            }
            return;
        }

        if (state == PlayerFishEvent.State.REEL_IN
                || state == PlayerFishEvent.State.FAILED_ATTEMPT
                || state == PlayerFishEvent.State.IN_GROUND
                || state == PlayerFishEvent.State.CAUGHT_ENTITY) {
            // 基岩端常见「点一下抛竿、再点一下收竿」或长按连发：收竿时立即兑现，避免 pending 被清掉钓不到
            Long start = pending.remove(id);
            if (start != null && now - granted.getOrDefault(id, 0L) >= CATCH_COOLDOWN_MS && isNearPond(p)) {
                ItemStack rod = heldRod(p);
                if (rod != null) {
                    granted.put(id, now);
                    FishHook hook = e.getHook();
                    if (hook != null && hook.isValid()) hook.remove();
                    if (state == PlayerFishEvent.State.CAUGHT_ENTITY) {
                        Entity caught = e.getCaught();
                        if (caught != null) caught.remove();
                        e.setCancelled(true);
                    }
                    giveCatch(p, plugin.shop.rodLevel(rod));
                }
            }
        }
    }

    /** 兜底：Geyser/基岩端有时只触发 use item 而不触发 FishHook 状态；同时拦截非法钓竿 */
    @EventHandler(priority = EventPriority.HIGH)
    public void onUseRod(PlayerInteractEvent e) {
        if (e.getAction() != Action.RIGHT_CLICK_AIR && e.getAction() != Action.RIGHT_CLICK_BLOCK) return;
        if (!plugin.voidWorld.enabled) return;
        Player p = e.getPlayer();
        ItemStack rod = heldRod(p);
        if (rod == null) return;
        boolean inVoid = plugin.voidWorld.worldName.equals(p.getWorld().getName());
        boolean mineRod = plugin.shop.isMineRod(rod);
        if (!inVoid && mineRod) {
            e.setCancelled(true);
            hintRod(p, "矿场专属钓竿只能在矿场世界使用，带出后无法钓鱼");
            return;
        }
        if (!inVoid) return;
        if (!mineRod) {
            e.setCancelled(true);
            hintRod(p, "矿场池塘只能使用矿场专属钓竿（中心工具商店 "
                    + plugin.shop.fmt(MineShop.MINE_ROD_PRICE) + " 积分兑换）");
            return;
        }
        if (!isNearPond(p)) return;
        scheduleCatch(p, rod);
    }

    /** 拒绝非法钓竿：取消事件、移除浮标与钓获物，并节流提示 */
    private void rejectRod(PlayerFishEvent e, Player p, String msg) {
        FishHook hook = e.getHook();
        if (hook != null && hook.isValid()) hook.remove();
        Entity caught = e.getCaught();
        if (caught != null) caught.remove();
        e.setCancelled(true);
        hintRod(p, msg);
    }

    private void hintRod(Player p, String msg) {
        UUID id = p.getUniqueId();
        long now = System.currentTimeMillis();
        if (now - rodHint.getOrDefault(id, 0L) < 1500L) return;
        rodHint.put(id, now);
        p.sendMessage(plugin.TAG + ChatColor.RED + msg);
    }

    /** 池沿附近（池塘 3..7,64,-7..-3，中心 5,65,-5） */
    private boolean isNearPond(Player p) {
        Location l = p.getLocation();
        if (l.getWorld() == null || !plugin.voidWorld.worldName.equals(l.getWorld().getName())) return false;
        return Math.abs(l.getX() - 5.0) <= 8.0 && Math.abs(l.getZ() + 5.0) <= 8.0;
    }

    /** 安排一次发奖（CAST / FISHING / 右键兜底共用 pending 去重，不依赖浮漂有效性） */
    private void scheduleCatch(Player p, ItemStack rod) {
        UUID id = p.getUniqueId();
        long now = System.currentTimeMillis();
        if (now - granted.getOrDefault(id, 0L) < CATCH_COOLDOWN_MS) return;
        if (pending.containsKey(id)) return;
        if (isWornOut(p, rod)) return;
        pending.put(id, now);
        // 钓竿专属升级：等级越高咬钩越快（Lv.0 3.0~5.0 秒 → Lv.6 1.1~1.9 秒）
        int lv = plugin.shop.rodLevel(rod);
        int minTicks = MineShop.rodMinTicks(lv), maxTicks = MineShop.rodMaxTicks(lv);
        long delay = minTicks + rnd.nextInt(Math.max(1, maxTicks - minTicks + 1));
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            Long start = pending.remove(id);
            if (start == null) return;
            if (!p.isOnline() || !plugin.voidWorld.worldName.equals(p.getWorld().getName())) return;
            ItemStack held = heldRod(p);
            if (held == null || !plugin.shop.isMineRod(held)) return;
            granted.put(id, System.currentTimeMillis());
            giveCatch(p, plugin.shop.rodLevel(held));
        }, delay);
    }

    /** 主手优先取钓竿，其次副手（适配基岩端） */
    private ItemStack heldRod(Player p) {
        ItemStack rod = p.getInventory().getItemInMainHand();
        if (rod != null && rod.getType() == Material.FISHING_ROD) return rod;
        rod = p.getInventory().getItemInOffHand();
        return (rod != null && rod.getType() == Material.FISHING_ROD) ? rod : null;
    }

    /** 升级钓竿耐久锁死在最后一格时禁止再钓，提示回铁砧修复 */
    private boolean isWornOut(Player p, ItemStack rod) {
        if (plugin.shop.rodLevel(rod) <= 0) return false;
        ItemMeta meta = rod.getItemMeta();
        if (!(meta instanceof Damageable)) return false;
        int max = MineShop.rodMaxDurability(rod);
        if (((Damageable) meta).getDamage() < max - 1) return false;
        UUID id = p.getUniqueId();
        long now = System.currentTimeMillis();
        if (now - wornHint.getOrDefault(id, 0L) >= 3000L) {
            wornHint.put(id, now);
            p.sendMessage(plugin.TAG + ChatColor.RED + "钓竿耐久已耗尽！手持钓竿点中心「铁砧」花 "
                    + MineShop.ROD_REPAIR_PRICE + " 积分修复，或继续升级");
        }
        return true;
    }

    /** 每竿消耗 1 点耐久（遵循耐久附魔减免）；普通钓竿耗尽损坏，升级钓竿锁定末格可修复 */
    private void damageHeldRod(Player p) {
        ItemStack main = p.getInventory().getItemInMainHand();
        boolean off = main == null || main.getType() != Material.FISHING_ROD;
        ItemStack rod = off ? p.getInventory().getItemInOffHand() : main;
        if (rod == null || rod.getType() != Material.FISHING_ROD) return;
        ItemMeta meta = rod.getItemMeta();
        if (!(meta instanceof Damageable)) return;
        int unbreaking = meta.getEnchantLevel(Enchantment.UNBREAKING);
        if (unbreaking > 0 && rnd.nextInt(unbreaking + 1) > 0) return;
        Damageable d = (Damageable) meta;
        int max = MineShop.rodMaxDurability(rod);
        int next = d.getDamage() + 1;
        if (next >= max) {
            if (plugin.shop.rodLevel(rod) > 0) {
                d.setDamage(max - 1);
                rod.setItemMeta(meta);
                setHeldRod(p, off, rod);
                wornHint.put(p.getUniqueId(), 0L);
                p.sendMessage(plugin.TAG + ChatColor.RED + "钓竿耐久耗尽！手持钓竿点中心「铁砧」花 "
                        + MineShop.ROD_REPAIR_PRICE + " 积分修复，或继续升级");
            } else {
                setHeldRod(p, off, null);
                p.sendMessage(plugin.TAG + ChatColor.RED + "钓竿耐久耗尽已损坏！可到中心工具商店重新兑换");
            }
            return;
        }
        d.setDamage(next);
        rod.setItemMeta(meta);
        setHeldRod(p, off, rod);
    }

    private void setHeldRod(Player p, boolean off, ItemStack rod) {
        if (off) p.getInventory().setItemInOffHand(rod);
        else p.getInventory().setItemInMainHand(rod);
    }

    /** 按钓竿等级加权抽取渔获，并写入售价加成与矿场专属标记（不可带出） */
    private ItemStack rollCatch(int rodLevel, boolean forceRare) {
        double rareMul = MineShop.rodRareMul(rodLevel);
        double wCommon = 100.0;
        double wTreasure = 28.0 * rareMul;
        double wRare = 8.0 * rareMul;
        double r = forceRare ? -1 : rnd.nextDouble() * (wCommon + wTreasure + wRare);
        Material[] pool = forceRare || r >= wCommon + wTreasure ? RARE
                : (r >= wCommon ? TREASURE : COMMON);
        Material mat = pool[rnd.nextInt(pool.length)];
        int bonus = MineShop.rodBonusOfLevel(rodLevel);
        double price = plugin.shop.fishPrices.getOrDefault(mat, 2.0) * (1.0 + bonus / 100.0);
        ItemStack it = new ItemStack(mat);
        ItemMeta meta = it.getItemMeta();
        if (meta != null) {
            meta.setDisplayName(ChatColor.AQUA + "【矿场渔获】" + cn(mat));
            List<String> lore = new ArrayList<>(Arrays.asList(
                    ChatColor.GOLD + "收购价: " + plugin.shop.fmt(price) + " 积分"
                            + (bonus > 0 ? ChatColor.GREEN + "（钓竿 +" + bonus + "%）" : ""),
                    ChatColor.GRAY + "池塘旁收购桶 / 矿场讲台可卖出",
                    ChatColor.YELLOW + "点击池塘收购桶一键出售渔获",
                    ChatColor.RED + "仅限矿场内流通，离开世界自动清空"
            ));
            meta.setLore(lore);
            meta.getPersistentDataContainer().set(plugin.shop.CATCH_KEY, PersistentDataType.BYTE, (byte) 1);
            if (bonus > 0) meta.getPersistentDataContainer().set(plugin.shop.ROD_BONUS_KEY, PersistentDataType.INTEGER, bonus);
            it.setItemMeta(meta);
        }
        return it;
    }

    /** 按钓竿等级发放 1~6 件渔获，Lv.6 每竿必出一件稀有珍品，并消耗 1 点钓竿耐久 */
    private void giveCatch(Player p, int rodLevel) {
        ItemStack held = heldRod(p);
        if (held == null || !plugin.shop.isMineRod(held)) return;
        if (isWornOut(p, held)) return;
        int[] range = MineShop.rodCountRange(rodLevel);
        int count = range[0] + rnd.nextInt(Math.max(1, range[1] - range[0] + 1));
        String lastName = "";
        boolean forcedRare = false;
        for (int i = 0; i < count; i++) {
            boolean mustRare = rodLevel >= MineShop.MAX_ROD_LEVEL && i == 0;
            ItemStack it = rollCatch(rodLevel, mustRare);
            Map<Integer, ItemStack> left = p.getInventory().addItem(it);
            if (!left.isEmpty()) {
                p.getWorld().dropItemNaturally(p.getLocation(), it);
            }
            lastName = cn(it.getType());
            if (mustRare) forcedRare = true;
        }
        p.sendMessage(plugin.TAG + ChatColor.GREEN + "钓到 " + ChatColor.AQUA + "【矿场渔获】×" + count
                + (count == 1 ? " " + lastName : "")
                + ChatColor.GRAY + "（池塘旁收购桶或矿场讲台可卖出）"
                + (rodLevel > 0 ? ChatColor.GOLD + " · Lv." + rodLevel + " " + MineShop.rodName(rodLevel) + "钓竿" : "")
                + (forcedRare ? ChatColor.LIGHT_PURPLE + " · 必出珍品！" : ""));
        damageHeldRod(p);
    }
}
