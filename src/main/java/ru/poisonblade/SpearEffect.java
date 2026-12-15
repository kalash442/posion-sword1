package ru.poisonblade;

import org.bukkit.Color;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.World;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.util.Vector;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/** Анимация копья: красная лента закручивается вдоль лезвия от одного конца к другому. */
public class SpearEffect implements Listener {

    private final PoisonBladePlugin plugin;
    private final Map<UUID, Long> last = new HashMap<>();

    public SpearEffect(PoisonBladePlugin plugin) {
        this.plugin = plugin;
    }

    private boolean isSpear(ItemStack item) {
        if (item == null || item.getType().isAir()) return false;
        ItemMeta meta = item.getItemMeta();
        if (meta == null || !meta.hasItemModel()) return false;
        NamespacedKey model = meta.getItemModel();
        for (String s : plugin.getConfig().getStringList("spear.item-models")) {
            NamespacedKey k = NamespacedKey.fromString(s.trim());
            if (k != null && k.equals(model)) return true;
        }
        return false;
    }

    @EventHandler
    public void onUse(PlayerInteractEvent e) {
        if (!plugin.getConfig().getBoolean("spear.enabled", true)) return;
        if (e.getHand() != EquipmentSlot.HAND) return;
        if (e.getAction() != Action.RIGHT_CLICK_AIR && e.getAction() != Action.RIGHT_CLICK_BLOCK) return;
        Player p = e.getPlayer();
        if (!p.isSneaking()) return;
        if (!isSpear(p.getInventory().getItemInMainHand())) return;

        long cd = (long) (plugin.getConfig().getDouble("spear.cooldown-seconds", 1.0) * 1000);
        long now = System.currentTimeMillis();
        Long prev = last.get(p.getUniqueId());
        if (prev != null && now - prev < cd) return;
        last.put(p.getUniqueId(), now);
        play(p);
    }

    private Color hex(String s, Color def) {
        try {
            return Color.fromRGB(Integer.parseInt(s.replace("#", "").trim(), 16));
        } catch (Exception ex) {
            return def;
        }
    }

    /** Запускает анимацию для игрока (можно вызвать командой /poisonblade spear [игрок]). */
    public void play(Player p) {
        FileConfiguration c = plugin.getConfig();
        final int duration = Math.max(4, c.getInt("spear.duration-ticks", 14));
        final double length = c.getDouble("spear.length", 2.4);
        final double radius = c.getDouble("spear.radius", 0.18);
        final double turns = c.getDouble("spear.turns", 3);
        final int strands = Math.max(1, c.getInt("spear.strands", 2));
        final int trail = Math.max(2, c.getInt("spear.trail-points", 12));
        final double trailLen = c.getDouble("spear.trail-length", 0.35);
        final double fwd = c.getDouble("spear.start-forward", 0.6);
        final double side = c.getDouble("spear.side", 0.35);
        final double down = c.getDouble("spear.down", 0.3);
        final float size = (float) c.getDouble("spear.particle-size", 1.0);
        final Color from = hex(c.getString("spear.color-start", "#FF2A2A"), Color.RED);
        final Color to = hex(c.getString("spear.color-end", "#7A0000"), Color.MAROON);
        final double step = trailLen / trail;
        final int total = (int) Math.ceil(duration * (1.0 + trailLen)) + 2;

        new BukkitRunnable() {
            int t = 0;

            @Override
            public void run() {
                if (!p.isOnline() || p.isDead() || t > total) {
                    cancel();
                    return;
                }
                World w = p.getWorld();
                org.bukkit.Location eye = p.getEyeLocation();
                Vector dir = eye.getDirection().normalize();
                Vector right = dir.clone().crossProduct(new Vector(0, 1, 0));
                if (right.lengthSquared() < 1.0E-6) right = new Vector(1, 0, 0);
                right.normalize();
                Vector up = right.clone().crossProduct(dir).normalize();

                // начало лезвия: рядом с правой рукой, чуть ниже глаз
                Vector start = eye.toVector()
                        .add(dir.clone().multiply(fwd))
                        .add(right.clone().multiply(side))
                        .add(up.clone().multiply(-down));

                double head = (double) t / duration;
                for (int k = 0; k < trail; k++) {
                    double pp = head - k * step;
                    if (pp < 0 || pp > 1) continue;
                    float sz = (float) (size * (1.0 - 0.5 * k / trail));
                    for (int s = 0; s < strands; s++) {
                        double ang = turns * 2 * Math.PI * pp + s * 2 * Math.PI / strands;
                        Vector pos = start.clone()
                                .add(dir.clone().multiply(length * pp))
                                .add(right.clone().multiply(Math.cos(ang) * radius))
                                .add(up.clone().multiply(Math.sin(ang) * radius));
                        w.spawnParticle(Particle.DUST_COLOR_TRANSITION, pos.toLocation(w), 1, 0, 0, 0, 0,
                                new Particle.DustTransition(from, to, sz));
                    }
                }
                t++;
            }
        }.runTaskTimer(plugin, 0L, 1L);
    }
}
