package me.limesugar.randommine;

import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.Material;
import org.bukkit.entity.Entity;
import org.bukkit.entity.FishHook;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerFishEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.UUID;

/**
 * 中心钓鱼池塘：只在 minevoid 虚空世界生效，抛竿入水后稳定产出「矿场渔获」，
 * 带可带出标记，可在池塘旁收购桶或矿场讲台卖出换矿场积分。
 */
public class MineFishing implements Listener {

    private final RandomMinePaper plugin;
    private final Random rnd = new Random();
    /** 正在等待发奖的玩家（一次抛竿只发一次） */
    private final Map<UUID, Long> pending = new HashMap<>();
    /** 最近发放时间，避免原版 CAUGHT_FISH 与自定义奖励重复 */
    private final Map<UUID, Long> granted = new HashMap<>();

    /** 权重渔获表：普通鱼 / 水产宝藏 / 稀有珍品 */
    private static final Material[] LOOT = {
            Material.COD, Material.COD, Material.COD,
            Material.SALMON, Material.SALMON,
            Material.TROPICAL_FISH, Material.TROPICAL_FISH,
            Material.PUFFERFISH,
            Material.PRISMARINE_SHARD, Material.PRISMARINE_SHARD,
            Material.RAW_IRON, Material.RAW_IRON,
            Material.LAPIS_LAZULI, Material.QUARTZ, Material.AMETHYST_SHARD,
            Material.RAW_GOLD, Material.RAW_GOLD,
            Material.NAME_TAG, Material.SADDLE,
            Material.NAUTILUS_SHELL, Material.GOLDEN_APPLE,
            Material.DIAMOND, Material.EMERALD,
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

    public static String cn(Material m) {
        return CN.getOrDefault(m, m.name());
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onFish(PlayerFishEvent e) {
        Player p = e.getPlayer();
        if (!plugin.voidWorld.enabled) return;
        if (!plugin.voidWorld.worldName.equals(p.getWorld().getName())) return;
        UUID id = p.getUniqueId();
        long now = System.currentTimeMillis();
        PlayerFishEvent.State state = e.getState();

        if (state == PlayerFishEvent.State.FISHING) {
            FishHook hook = e.getHook();
            if (hook == null || !hook.isValid()) return;
            // 旧奖励去重窗口内不重复发奖
            if (now - granted.getOrDefault(id, 0L) < 2500L) return;
            if (pending.containsKey(id)) return;
            pending.put(id, now);
            long delay = 24L + rnd.nextInt(24); // 1.2 ~ 2.4 秒，Java / 基岩端都能稳定触发
            Bukkit.getScheduler().runTaskLater(plugin, () -> {
                Long start = pending.remove(id);
                if (start == null) return;
                if (!p.isOnline() || !plugin.voidWorld.worldName.equals(p.getWorld().getName())) return;
                ItemStack rod = p.getInventory().getItemInMainHand();
                if (rod == null || rod.getType() != Material.FISHING_ROD) {
                    rod = p.getInventory().getItemInOffHand();
                }
                if (rod == null || rod.getType() != Material.FISHING_ROD) return;
                if (hook == null || !hook.isValid()) return;
                granted.put(id, System.currentTimeMillis());
                hook.remove();
                giveCatch(p, rollCatch());
            }, delay);
            return;
        }

        if (state == PlayerFishEvent.State.CAUGHT_FISH) {
            // 自定义奖励已发放：取消原版掉落，避免重复给鱼
            if (now - granted.getOrDefault(id, 0L) < 2500L) {
                e.setCancelled(true);
                return;
            }
            // 原版先咬钩（例如基岩端）：替换成矿场渔获
            if (pending.remove(id) != null) {
                granted.put(id, now);
                Entity caught = e.getCaught();
                if (caught != null) caught.remove();
                e.setCancelled(true);
                giveCatch(p, rollCatch());
            }
            return;
        }

        if (state == PlayerFishEvent.State.REEL_IN
                || state == PlayerFishEvent.State.FAILED_ATTEMPT
                || state == PlayerFishEvent.State.IN_GROUND
                || state == PlayerFishEvent.State.CAUGHT_ENTITY) {
            pending.remove(id);
        }
    }

    /** 按权重随机生成一件矿场渔获，并打上可带出标记 */
    public ItemStack rollCatch() {
        Material mat = LOOT[rnd.nextInt(LOOT.length)];
        double price = plugin.shop.fishPrices.getOrDefault(mat, 10.0);
        ItemStack it = new ItemStack(mat);
        ItemMeta meta = it.getItemMeta();
        if (meta != null) {
            meta.setDisplayName(ChatColor.AQUA + "【矿场渔获】" + cn(mat));
            List<String> lore = new ArrayList<>(Arrays.asList(
                    ChatColor.GOLD + "收购价: " + plugin.shop.fmt(price) + " 积分",
                    ChatColor.GRAY + "池塘旁收购桶 / 矿场讲台可卖出",
                    ChatColor.YELLOW + "点击池塘收购桶一键出售渔获"
            ));
            meta.setLore(lore);
            meta.getPersistentDataContainer().set(plugin.shop.SHOP_KEY, PersistentDataType.BYTE, (byte) 1);
            it.setItemMeta(meta);
        }
        return plugin.shop.markShopItem(it);
    }

    private void giveCatch(Player p, ItemStack it) {
        Map<Integer, ItemStack> left = p.getInventory().addItem(it);
        if (!left.isEmpty()) {
            p.getWorld().dropItemNaturally(p.getLocation(), it);
        }
        p.sendMessage(plugin.TAG + ChatColor.GREEN + "钓到 " + ChatColor.AQUA + "【矿场渔获】"
                + cn(it.getType()) + ChatColor.GRAY + "（池塘旁收购桶或矿场讲台可卖出）");
    }
}
