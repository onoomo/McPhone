package me.limesugar.randommine;

import org.bukkit.ChatColor;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBurnEvent;
import org.bukkit.event.block.BlockExplodeEvent;
import org.bukkit.event.block.BlockFadeEvent;
import org.bukkit.event.block.BlockPistonExtendEvent;
import org.bukkit.event.block.BlockPistonRetractEvent;
import org.bukkit.event.block.BlockSpreadEvent;
import org.bukkit.event.block.FluidLevelChangeEvent;
import org.bukkit.event.entity.EntityChangeBlockEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.entity.EntitySpawnEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.AsyncPlayerChatEvent;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.event.world.StructureGrowEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;

import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

/**
 * 矿场世界插件隔离护盾：
 * 在事件层面把 minevoid 与外部插件切开——外部命令、外部 GUI、聊天频道、
 * 活塞/爆炸/生长/流体/燃烧/实体生成等一律不得影响矿场世界。
 * 注意：Bukkit 无法拦截其他插件直接调用 player.sendMessage() / inventory.clear() 等 API，
 * 要做到 100% 物理隔离请在独立 Paper 实例上只装 RandomMinePaper。
 */
public class IsolationShield implements Listener {

    public final RandomMinePaper plugin;
    public boolean enabled = true;
    public boolean blockCommands = true;
    public boolean blockExternalGui = true;
    public boolean freezePhysics = true;
    public boolean chatIsolation = true;

    private static final Set<String> MINE_COMMANDS = new HashSet<>(Set.of(
            "rmine", "mine", "randommine", "kuangchang"));

    public IsolationShield(RandomMinePaper plugin) {
        this.plugin = plugin;
    }

    public void load(ConfigurationSection s) {
        if (s == null) return;
        enabled = s.getBoolean("enabled", true);
        blockCommands = s.getBoolean("block-commands", true);
        blockExternalGui = s.getBoolean("block-external-gui", true);
        freezePhysics = s.getBoolean("freeze-physics", true);
        chatIsolation = s.getBoolean("chat-isolation", true);
    }

    public void save(ConfigurationSection s) {
        s.set("enabled", enabled);
        s.set("block-commands", blockCommands);
        s.set("block-external-gui", blockExternalGui);
        s.set("freeze-physics", freezePhysics);
        s.set("chat-isolation", chatIsolation);
    }

    private boolean active() {
        return enabled && plugin.voidWorld.enabled;
    }

    private boolean inVoid(World w) {
        return active() && w != null && plugin.voidWorld.worldName.equals(w.getName());
    }

    private boolean inVoid(Location l) {
        return l != null && inVoid(l.getWorld());
    }

    private boolean inVoid(Player p) {
        return p != null && inVoid(p.getWorld());
    }

    /** 本插件自己的 GUI（MineShop / MineBot / RandomMinePaper 的 InventoryHolder） */
    private boolean isMineInventory(Inventory inv) {
        if (inv == null) return false;
        InventoryHolder h = inv.getHolder();
        return h != null && h.getClass().getName().startsWith("me.limesugar.randommine.");
    }

    /** 矿场世界内屏蔽一切外部插件命令，只放行 /rmine 系列 */
    @EventHandler(priority = EventPriority.HIGHEST)
    public void onCommand(PlayerCommandPreprocessEvent e) {
        if (!active() || !blockCommands || !inVoid(e.getPlayer())) return;
        String raw = e.getMessage();
        if (raw == null || !raw.trim().startsWith("/")) return;
        String cmd = raw.trim().substring(1).split("[\\s:]+", 2)[0].toLowerCase(Locale.ROOT);
        if (MINE_COMMANDS.contains(cmd)) return;
        e.setCancelled(true);
        e.getPlayer().sendMessage(plugin.TAG + ChatColor.RED
                + "矿场世界已开启插件隔离，仅允许 /rmine 命令；点中心按钮返回主世界后再使用其他命令");
    }

    /** 聊天双向隔离：矿场内外互不收发聊天，外部聊天插件无法介入 */
    @EventHandler(priority = EventPriority.HIGHEST)
    public void onChat(AsyncPlayerChatEvent e) {
        if (!active() || !chatIsolation) return;
        boolean senderInVoid = plugin.voidWorld.worldName.equals(e.getPlayer().getWorld().getName());
        e.getRecipients().removeIf(p -> {
            if (p == null || p.getWorld() == null) return false;
            boolean targetInVoid = plugin.voidWorld.worldName.equals(p.getWorld().getName());
            return senderInVoid ? !targetInVoid : targetInVoid;
        });
    }

    /** 矿场世界内禁止打开/操作外部插件的 GUI（商店、菜单、赌场等） */
    @EventHandler(priority = EventPriority.HIGHEST)
    public void onInventoryClick(InventoryClickEvent e) {
        if (!active() || !blockExternalGui || !(e.getWhoClicked() instanceof Player p)) return;
        if (!inVoid(p)) return;
        Inventory top = e.getView().getTopInventory();
        InventoryHolder h = top == null ? null : top.getHolder();
        // 放行原版方块容器（如机器人产出箱），避免隔离护盾误拦玩家取物
        if (h == null || h instanceof Player || h instanceof org.bukkit.block.BlockState || isMineInventory(top)) return;
        e.setCancelled(true);
        p.sendMessage(plugin.TAG + ChatColor.RED + "矿场世界已隔离外部插件界面");
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onInventoryDrag(InventoryDragEvent e) {
        if (!active() || !blockExternalGui || !(e.getWhoClicked() instanceof Player p)) return;
        if (!inVoid(p)) return;
        Inventory top = e.getView().getTopInventory();
        InventoryHolder h = top == null ? null : top.getHolder();
        // 放行原版方块容器（如机器人产出箱），避免隔离护盾误拦玩家取物
        if (h == null || h instanceof Player || h instanceof org.bukkit.block.BlockState || isMineInventory(top)) return;
        e.setCancelled(true);
    }

    // ---------- 方块物理 / 爆炸 / 生长 / 流体：矿场世界一律冻结 ----------

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onPistonExtend(BlockPistonExtendEvent e) {
        if (active() && freezePhysics && inVoid(e.getBlock().getWorld())) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onPistonRetract(BlockPistonRetractEvent e) {
        if (active() && freezePhysics && inVoid(e.getBlock().getWorld())) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onBlockExplode(BlockExplodeEvent e) {
        if (active() && freezePhysics && inVoid(e.getBlock().getWorld())) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onEntityExplode(EntityExplodeEvent e) {
        if (active() && freezePhysics && inVoid(e.getLocation())) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onBlockBurn(BlockBurnEvent e) {
        if (active() && freezePhysics && inVoid(e.getBlock().getWorld())) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onBlockFade(BlockFadeEvent e) {
        if (active() && freezePhysics && inVoid(e.getBlock().getWorld())) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onBlockSpread(BlockSpreadEvent e) {
        if (active() && freezePhysics && inVoid(e.getBlock().getWorld())) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onFluidLevelChange(FluidLevelChangeEvent e) {
        if (active() && freezePhysics && inVoid(e.getBlock().getWorld())) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onStructureGrow(StructureGrowEvent e) {
        if (active() && freezePhysics && inVoid(e.getWorld())) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onEntityChangeBlock(EntityChangeBlockEvent e) {
        if (active() && freezePhysics && inVoid(e.getBlock().getWorld())) e.setCancelled(true);
    }

    /** 矿场世界禁止一切非玩家/掉落物/经验球的实体生成（覆盖外部插件刷怪、刷船、刷矿车、盔甲架等） */
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onEntitySpawn(EntitySpawnEvent e) {
        if (!active() || !inVoid(e.getLocation())) return;
        EntityType t = e.getEntityType();
        if (t == EntityType.PLAYER || t == EntityType.ITEM || t == EntityType.EXPERIENCE_ORB
                || t == EntityType.FISHING_BOBBER) return; // 钓鱼浮标不是生物
        if (plugin.voidWorld.isSpawningTimerText() || plugin.voidWorld.isSpawningBoardText()) return; // 本插件浮空字
        e.setCancelled(true);
    }
}
