package ru.poisonblade;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.damage.DamageSource;
import org.bukkit.damage.DamageType;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Tameable;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityResurrectEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.util.Vector;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public class PoisonBladePlugin extends JavaPlugin implements Listener {

    private NamespacedKey modelKey;
    private SpearEffect spearEffect;
    private final Map<UUID, Long> shockCd = new HashMap<>();
    private final Map<UUID, Long> cureCd = new HashMap<>();
    private final Map<UUID, BladeKill> bladeKills = new HashMap<>();

    private record BladeKill(String killer, long time) {}

    @Override
    public void onEnable() {
        saveDefaultConfig();
        modelKey = NamespacedKey.fromString(getConfig().getString("item-model", "server:poison_blade"));
        getServer().getPluginManager().registerEvents(this, this);
        spearEffect = new SpearEffect(this);
        getServer().getPluginManager().registerEvents(spearEffect, this);
    }

    private boolean isBlade(ItemStack item) {
        if (item == null || item.getType().isAir()) return false;
        ItemMeta meta = item.getItemMeta();
        return meta != null && meta.hasItemModel() && modelKey.equals(meta.getItemModel());
    }

    private boolean isTarget(Player owner, LivingEntity t) {
        if (t.equals(owner) || t instanceof ArmorStand || t.isDead()) return false;
        if (t instanceof Player p && (p.getGameMode() == GameMode.CREATIVE || p.getGameMode() == GameMode.SPECTATOR)) return false;
        if (t instanceof Tameable tm && owner.getUniqueId().equals(tm.getOwnerUniqueId())) return false;
        return true;
    }

    // ---------- Удар: яд на 2 сек, суммируется до 8 ударов ----------
    @EventHandler(ignoreCancelled = true)
    public void onHit(EntityDamageByEntityEvent e) {
        if (!(e.getDamager() instanceof Player p)) return;
        if (e.getCause() != EntityDamageEvent.DamageCause.ENTITY_ATTACK) return;
        if (!(e.getEntity() instanceof LivingEntity t)) return;
        if (!isBlade(p.getInventory().getItemInMainHand())) return;
        if (!isTarget(p, t)) return;

        int add = getConfig().getInt("hit.poison-seconds", 2) * 20;
        int cap = add * getConfig().getInt("hit.max-hits", 8);
        int amp = getConfig().getInt("hit.amplifier", 0);

        PotionEffect cur = t.getPotionEffect(PotionEffectType.POISON);
        int dur = add;
        if (cur != null) {
            if (cur.getDuration() < 0) return; // бесконечный яд не трогаем
            amp = Math.max(amp, cur.getAmplifier());
            dur = Math.min(cur.getDuration() + add, Math.max(cap, cur.getDuration()));
        }
        t.addPotionEffect(new PotionEffect(PotionEffectType.POISON, dur, amp, false, true, true));
    }

    // ---------- ПКМ / Шифт+ПКМ ----------
    @EventHandler
    public void onUse(PlayerInteractEvent e) {
        if (e.getHand() != EquipmentSlot.HAND) return;
        if (e.getAction() != Action.RIGHT_CLICK_AIR && e.getAction() != Action.RIGHT_CLICK_BLOCK) return;
        Player p = e.getPlayer();
        if (!isBlade(p.getInventory().getItemInMainHand())) return;

        if (p.isSneaking()) {
            if (onCooldown(p, cureCd, "cure.cooldown-seconds")) return;
            cure(p);
        } else {
            if (onCooldown(p, shockCd, "shockwave.cooldown-seconds")) return;
            shockwave(p);
        }
    }

    private boolean onCooldown(Player p, Map<UUID, Long> map, String path) {
        long cd = (long) (getConfig().getDouble(path, 0) * 1000);
        long now = System.currentTimeMillis();
        Long last = map.get(p.getUniqueId());
        if (cd > 0 && last != null && now - last < cd) {
            double left = (cd - (now - last)) / 1000.0;
            p.sendActionBar(Component.text(String.format("Перезарядка: %.1f c", left), NamedTextColor.RED));
            return true;
        }
        map.put(p.getUniqueId(), now);
        return false;
    }

    private void shockwave(Player p) {
        double r = getConfig().getDouble("shockwave.radius", 4);
        double kb = getConfig().getDouble("shockwave.knockback", 1.2);
        double vy = getConfig().getDouble("shockwave.vertical", 0.4);
        int ticks = getConfig().getInt("shockwave.poison-seconds", 5) * 20;
        int amp = getConfig().getInt("shockwave.poison-amplifier", 1);
        Location c = p.getLocation();

        for (Entity en : p.getNearbyEntities(r, r, r)) {
            if (!(en instanceof LivingEntity t) || !isTarget(p, t)) continue;
            if (t.getLocation().distanceSquared(c) > r * r) continue;

            Vector dir = t.getLocation().toVector().subtract(c.toVector());
            dir.setY(0);
            if (dir.lengthSquared() < 1.0E-4) dir = c.getDirection().setY(0);
            if (dir.lengthSquared() < 1.0E-4) dir = new Vector(1, 0, 0);
            dir.normalize().multiply(kb).setY(vy);
            t.setVelocity(dir);

            PotionEffect cur = t.getPotionEffect(PotionEffectType.POISON);
            if (cur == null || cur.getDuration() >= 0) {
                int dur = ticks, a = amp;
                if (cur != null) { dur = Math.max(dur, cur.getDuration()); a = Math.max(a, cur.getAmplifier()); }
                t.addPotionEffect(new PotionEffect(PotionEffectType.POISON, dur, a, false, true, true));
            }
        }

        // визуальный эффект: расширяющееся кольцо
        for (double rad = 0.8; rad <= r; rad += 0.8) {
            int points = (int) (rad * 10);
            for (int i = 0; i < points; i++) {
                double ang = 2 * Math.PI * i / points;
                p.getWorld().spawnParticle(Particle.HAPPY_VILLAGER,
                        c.getX() + Math.cos(ang) * rad, c.getY() + 0.2, c.getZ() + Math.sin(ang) * rad,
                        1, 0.05, 0.05, 0.05, 0);
            }
        }
        p.getWorld().playSound(c, Sound.ENTITY_GENERIC_EXPLODE, 0.6f, 1.6f);
        p.getWorld().playSound(c, Sound.BLOCK_BREWING_STAND_BREW, 1f, 0.8f);
    }

    private void cure(Player p) {
        double r = getConfig().getDouble("cure.radius", 10);
        double dmg = getConfig().getDouble("cure.damage", 6.0);
        boolean onlyPoisoned = getConfig().getBoolean("cure.only-poisoned", true);
        Location c = p.getLocation();

        for (Entity en : p.getNearbyEntities(r, r, r)) {
            if (!(en instanceof LivingEntity t) || !isTarget(p, t)) continue;
            if (t.getLocation().distanceSquared(c) > r * r) continue;
            boolean poisoned = t.hasPotionEffect(PotionEffectType.POISON);
            if (onlyPoisoned && !poisoned) continue;

            t.removePotionEffect(PotionEffectType.POISON);
            trueDamage(p, t, dmg);
            t.getWorld().spawnParticle(Particle.DAMAGE_INDICATOR, t.getLocation().add(0, t.getHeight() / 2, 0), 6, 0.3, 0.3, 0.3, 0);
        }
        p.getWorld().playSound(c, Sound.ENTITY_WITCH_DRINK, 1f, 0.7f);
    }

    /**
     * Чистый урон: игнорирует броню, зачарования, сопротивление и поглощение.
     * Если урон смертельный, наносится обычный урон "магией" от имени игрока:
     * тотем бессмертия срабатывает, а сообщение о смерти нормальное.
     */
    private void trueDamage(Player source, LivingEntity t, double amount) {
        double hp = t.getHealth();
        if (hp <= amount) {
            if (t instanceof Player) bladeKills.put(t.getUniqueId(), new BladeKill(source.getName(), System.currentTimeMillis()));
            DamageSource src = DamageSource.builder(DamageType.INDIRECT_MAGIC)
                    .withCausingEntity(source).withDirectEntity(source).build();
            t.damage(1000.0, src);
        } else {
            t.setHealth(hp - amount);
            t.playHurtAnimation(0f);
        }
    }

    @EventHandler
    public void onResurrect(EntityResurrectEvent e) {
        if (!e.isCancelled()) bladeKills.remove(e.getEntity().getUniqueId()); // тотем спас - это не смерть
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onDeath(PlayerDeathEvent e) {
        BladeKill k = bladeKills.remove(e.getEntity().getUniqueId());
        if (k == null || System.currentTimeMillis() - k.time() > 3000) return;
        String msg = getConfig().getString("cure.death-message",
                "<green><victim></green> <gray>был отравлен ядом клинка игрока</gray> <green><killer></green>");
        e.deathMessage(MiniMessage.miniMessage().deserialize(msg,
                Placeholder.unparsed("victim", e.getEntity().getName()),
                Placeholder.unparsed("killer", k.killer())));
    }

    // ---------- /poisonblade give [игрок] ----------
    @Override
    public boolean onCommand(CommandSender sender, Command cmd, String label, String[] args) {
        if (args.length >= 1 && args[0].equalsIgnoreCase("give")) {
            if (!sender.hasPermission("poisonblade.give")) {
                sender.sendMessage(Component.text("Нет прав.", NamedTextColor.RED));
                return true;
            }
            Player target = args.length >= 2 ? getServer().getPlayer(args[1])
                    : (sender instanceof Player pl ? pl : null);
            if (target == null) {
                sender.sendMessage(Component.text("Игрок не найден.", NamedTextColor.RED));
                return true;
            }
            target.getInventory().addItem(createBlade());
            sender.sendMessage(Component.text("Выдан Ядовитый клинок: " + target.getName(), NamedTextColor.GREEN));
            return true;
        }
        if (args.length >= 1 && args[0].equalsIgnoreCase("spear")) {
            if (!sender.hasPermission("poisonblade.spear")) {
                sender.sendMessage(Component.text("Нет прав.", NamedTextColor.RED));
                return true;
            }
            Player target = args.length >= 2 ? getServer().getPlayer(args[1])
                    : (sender instanceof Player pl ? pl : null);
            if (target == null) {
                sender.sendMessage(Component.text("Игрок не найден.", NamedTextColor.RED));
                return true;
            }
            spearEffect.play(target);
            return true;
        }
        sender.sendMessage(Component.text("/poisonblade give [игрок] | /poisonblade spear [игрок]", NamedTextColor.GRAY));
        return true;
    }

    // ---------- Создание предмета с описанием из config.yml ----------
    private ItemStack createBlade() {
        Material mat = Material.matchMaterial(getConfig().getString("item.base-material", "NETHERITE_SWORD"));
        if (mat == null) mat = Material.NETHERITE_SWORD;
        ItemStack item = new ItemStack(mat);
        ItemMeta meta = item.getItemMeta();
        MiniMessage mm = MiniMessage.miniMessage();
        meta.setItemModel(modelKey);
        meta.displayName(mm.deserialize(fill(getConfig().getString("item.name", "<!i><b><green>Ядовитый клинок"))));

        double shockCd = getConfig().getDouble("shockwave.cooldown-seconds", 0);
        double cureCd = getConfig().getDouble("cure.cooldown-seconds", 0);
        List<Component> lore = new ArrayList<>();
        for (String line : getConfig().getStringList("item.lore")) {
            if (line.contains("%shock_cd%") && shockCd <= 0) continue; // нет перезарядки - строку не показываем
            if (line.contains("%cure_cd%") && cureCd <= 0) continue;
            lore.add(mm.deserialize(fill(line)));
        }
        meta.lore(lore);
        meta.setUnbreakable(getConfig().getBoolean("item.unbreakable", true));
        item.setItemMeta(meta);
        return item;
    }

    private String fill(String s) {
        var c = getConfig();
        return s.replace("%hit_seconds%", fmt(c.getDouble("hit.poison-seconds", 2)))
                .replace("%max_hits%", fmt(c.getDouble("hit.max-hits", 8)))
                .replace("%shock_radius%", fmt(c.getDouble("shockwave.radius", 4)))
                .replace("%shock_seconds%", fmt(c.getDouble("shockwave.poison-seconds", 5)))
                .replace("%shock_level%", roman(c.getInt("shockwave.poison-amplifier", 1) + 1))
                .replace("%shock_cd%", fmt(c.getDouble("shockwave.cooldown-seconds", 0)))
                .replace("%cure_radius%", fmt(c.getDouble("cure.radius", 10)))
                .replace("%cure_damage%", fmt(c.getDouble("cure.damage", 6)))
                .replace("%cure_cd%", fmt(c.getDouble("cure.cooldown-seconds", 0)));
    }

    private String fmt(double d) {
        return d == Math.floor(d) ? String.valueOf((long) d) : String.valueOf(d);
    }

    private String roman(int n) {
        String[] r = {"", "I", "II", "III", "IV", "V", "VI", "VII", "VIII", "IX", "X"};
        return n >= 1 && n < r.length ? r[n] : String.valueOf(n);
    }
}
