package com.questboard.quest;

import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.minecraft.entity.AreaEffectCloudEntity;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityType;
import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.TntEntity;
import net.minecraft.entity.damage.DamageSource;
import net.minecraft.entity.passive.TameableEntity;
import net.minecraft.entity.projectile.ProjectileEntity;
import net.minecraft.registry.tag.DamageTypeTags;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.text.Text;
import net.minecraft.util.Formatting;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

public class BossProtectionHandler {
    public static final Set<String> PROTECTED_BOSS_IDS = Set.of(
            "bosses_of_mass_destruction:void_blossom",
            "bosses_of_mass_destruction:lich",
            "bosses_of_mass_destruction:gauntlet",
            "bosses_of_mass_destruction:obsidilith"
    );

    private static final long WARN_COOLDOWN_MS = 2000L;
    private static final Map<UUID, Long> LAST_WARN_MS = new HashMap<>();

    public static void register() {
        ServerLivingEntityEvents.ALLOW_DAMAGE.register(BossProtectionHandler::onAllowDamage);
    }

    public static boolean isProtectedBoss(LivingEntity entity) {
        if (entity == null) return false;
        return PROTECTED_BOSS_IDS.contains(EntityType.getId(entity.getType()).toString());
    }

    public static ServerPlayerEntity resolvePlayer(Entity entity) {
        if (entity == null) return null;
        if (entity instanceof ServerPlayerEntity player) return player;
        if (entity instanceof TameableEntity tame && tame.getOwner() instanceof ServerPlayerEntity owner) return owner;
        if (entity instanceof ProjectileEntity proj && proj.getOwner() instanceof ServerPlayerEntity owner) return owner;
        if (entity instanceof AreaEffectCloudEntity cloud && cloud.getOwner() instanceof ServerPlayerEntity owner) return owner;
        if (entity instanceof TntEntity tnt && tnt.getOwner() instanceof ServerPlayerEntity owner) return owner;
        return null;
    }

    private static boolean onAllowDamage(LivingEntity entity, DamageSource source, float amount) {
        if (entity.getWorld().isClient) return true;
        if (!isProtectedBoss(entity)) return true;
        if (source.isIn(DamageTypeTags.BYPASSES_INVULNERABILITY)) return true;

        ServerPlayerEntity player = resolvePlayer(source.getAttacker());
        if (player == null) {
            player = resolvePlayer(source.getSource());
        }
        if (player == null) {
            return false;
        }

        MinecraftServer server = player.getServer();
        if (server == null) return false;

        String bossId = EntityType.getId(entity.getType()).toString();
        String dimId = entity.getWorld().getRegistryKey().getValue().toString();
        long now = System.currentTimeMillis();

        // Xóa ngay các quest đã hết hạn của người chơi trước khi kiểm tra sát thương boss
        PlayerQuestState state = PlayerQuestState.get(server);
        List<PlayerQuestEntry> expired = state.prunePlayerExpired(server, player.getUuid(), now);
        boolean hadExpiredForThisBoss = matchesBossEntry(expired, bossId, dimId);

        PartyState.Party party = PartyState.get(server).getPartyOf(player.getUuid());
        if (party == null) {
            if (hadExpiredForThisBoss) {
                sendWarn(player, "Nhiệm vụ hạng S của Boss này đã hết hạn sau lần làm mới bảng!");
            } else {
                sendWarn(player, "Bạn cần tham gia Party và có nhiệm vụ hạng S tương ứng để đánh Boss này!");
            }
            return false;
        }

        if (!hasMatchingSRankQuest(server, player.getUuid(), bossId, dimId, now)) {
            if (hadExpiredForThisBoss) {
                sendWarn(player, "Nhiệm vụ hạng S của Boss này đã hết hạn sau lần làm mới bảng và đã bị xóa!");
            } else {
                sendWarn(player, "Party của bạn chưa nhận (hoặc đã hoàn thành mục tiêu) nhiệm vụ hạng S của Boss này!");
            }
            return false;
        }
        return true;
    }

    private static boolean matchesBossEntry(List<PlayerQuestEntry> entries, String bossId, String dimId) {
        for (PlayerQuestEntry entry : entries) {
            if (entry.rank != QuestRank.S || entry.category != QuestCategory.SLAY) continue;
            QuestDefinition def = QuestRegistry.getById(entry.questId);
            if (def == null || def.slayTargets == null) continue;
            for (int i = 0; i < def.slayTargets.size(); i++) {
                QuestDefinition.SlayTarget t = def.slayTargets.get(i);
                if (t.dimension != null && !t.dimension.isEmpty() && !t.dimension.equals(dimId)) continue;
                if (t.entities != null && t.entities.contains(bossId)) {
                    return true;
                }
            }
        }
        return false;
    }

    private static boolean hasMatchingSRankQuest(MinecraftServer server, UUID playerId, String bossId, String dimId, long now) {
        PlayerQuestState state = PlayerQuestState.get(server);
        for (PlayerQuestEntry entry : state.getActive(playerId).values()) {
            if (entry.isExpired(now)) continue;
            if (entry.rank != QuestRank.S || entry.category != QuestCategory.SLAY) continue;
            QuestDefinition def = QuestRegistry.getById(entry.questId);
            if (def == null || def.slayTargets == null) continue;
            for (int i = 0; i < def.slayTargets.size(); i++) {
                QuestDefinition.SlayTarget t = def.slayTargets.get(i);
                int cur = i < entry.slayProgress.size() ? entry.slayProgress.get(i) : 0;
                if (cur >= t.count) continue;
                if (t.dimension != null && !t.dimension.isEmpty() && !t.dimension.equals(dimId)) continue;
                if (t.entities != null && t.entities.contains(bossId)) {
                    return true;
                }
            }
        }
        return false;
    }

    private static void sendWarn(ServerPlayerEntity player, String message) {
        long now = System.currentTimeMillis();
        Long last = LAST_WARN_MS.get(player.getUuid());
        if (last == null || now - last >= WARN_COOLDOWN_MS) {
            LAST_WARN_MS.put(player.getUuid(), now);
            player.sendMessage(Text.literal(message).formatted(Formatting.RED), true);
        }
    }
}
