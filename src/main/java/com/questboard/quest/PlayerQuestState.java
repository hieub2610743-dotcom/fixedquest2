package com.questboard.quest;

import com.questboard.NoticeBoardQuestsMod;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.nbt.NbtElement;
import net.minecraft.nbt.NbtList;
import net.minecraft.nbt.NbtString;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.text.Text;
import net.minecraft.util.Formatting;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.PersistentState;

import java.util.*;

public class PlayerQuestState extends PersistentState {
    private static final String DATA_KEY = NoticeBoardQuestsMod.MOD_ID + "_player_quests";

    private final Map<UUID, Map<UUID, PlayerQuestEntry>> activeByPlayer = new HashMap<>();
    private final Map<UUID, Set<UUID>> completedByPlayer = new HashMap<>();

    public static PlayerQuestState get(MinecraftServer server) {
        return server.getOverworld().getPersistentStateManager().getOrCreate(
                PlayerQuestState::fromNbt,
                PlayerQuestState::new,
                DATA_KEY
        );
    }

    public Map<UUID, PlayerQuestEntry> getActive(UUID playerId) {
        return activeByPlayer.computeIfAbsent(playerId, k -> new LinkedHashMap<>());
    }

    public Set<UUID> getCompleted(UUID playerId) {
        return completedByPlayer.computeIfAbsent(playerId, k -> new HashSet<>());
    }

    public PlayerQuestEntry getActiveEntry(UUID playerId, UUID instanceId) {
        return getActive(playerId).get(instanceId);
    }

    public boolean isCompleted(UUID playerId, UUID instanceId) {
        return getCompleted(playerId).contains(instanceId);
    }

    public void accept(UUID playerId, QuestInstance inst, QuestDefinition def,
                       String boardDimId, BlockPos boardPos, long expiresAtEpochMs) {
        getActive(playerId).put(
                inst.instanceId,
                PlayerQuestEntry.create(inst, def, boardDimId, boardPos, expiresAtEpochMs)
        );
        markDirty();
    }

    public void abandon(UUID playerId, UUID instanceId) {
        if (getActive(playerId).remove(instanceId) != null) {
            markDirty();
        }
    }

    public void markCompleted(UUID playerId, UUID instanceId) {
        getActive(playerId).remove(instanceId);
        Set<UUID> comp = getCompleted(playerId);
        comp.add(instanceId);
        if (comp.size() > 500) {
            Iterator<UUID> it = comp.iterator();
            for (int i = 0; i < 100 && it.hasNext(); i++) {
                it.next();
                it.remove();
            }
        }
        markDirty();
    }

    public int pruneAllExpired(MinecraftServer server, long nowEpochMs) {
        int totalRemoved = 0;
        for (Map.Entry<UUID, Map<UUID, PlayerQuestEntry>> playerEntry : activeByPlayer.entrySet()) {
            UUID playerId = playerEntry.getKey();
            Map<UUID, PlayerQuestEntry> act = playerEntry.getValue();
            if (act == null || act.isEmpty()) continue;

            List<PlayerQuestEntry> removed = new ArrayList<>();
            Iterator<Map.Entry<UUID, PlayerQuestEntry>> it = act.entrySet().iterator();
            while (it.hasNext()) {
                PlayerQuestEntry entry = it.next().getValue();
                if (entry == null || entry.isExpired(nowEpochMs)) {
                    it.remove();
                    if (entry != null) removed.add(entry);
                }
            }
            if (!removed.isEmpty()) {
                totalRemoved += removed.size();
                notifyExpired(server, playerId, removed);
            }
        }
        if (totalRemoved > 0) {
            markDirty();
        }
        return totalRemoved;
    }

    public List<PlayerQuestEntry> prunePlayerExpired(MinecraftServer server, UUID playerId, long nowEpochMs) {
        Map<UUID, PlayerQuestEntry> act = activeByPlayer.get(playerId);
        if (act == null || act.isEmpty()) return Collections.emptyList();

        List<PlayerQuestEntry> removed = new ArrayList<>();
        Iterator<Map.Entry<UUID, PlayerQuestEntry>> it = act.entrySet().iterator();
        while (it.hasNext()) {
            PlayerQuestEntry entry = it.next().getValue();
            if (entry == null || entry.isExpired(nowEpochMs)) {
                it.remove();
                if (entry != null) removed.add(entry);
            }
        }
        if (!removed.isEmpty()) {
            markDirty();
            notifyExpired(server, playerId, removed);
        }
        return removed;
    }

    public int purgeForBoard(MinecraftServer server, String dimId, BlockPos boardPos,
                             Set<UUID> oldInstanceIds, long nowEpochMs) {
        int totalRemoved = 0;
        for (Map.Entry<UUID, Map<UUID, PlayerQuestEntry>> playerEntry : activeByPlayer.entrySet()) {
            UUID playerId = playerEntry.getKey();
            Map<UUID, PlayerQuestEntry> act = playerEntry.getValue();
            if (act == null || act.isEmpty()) continue;

            List<PlayerQuestEntry> removed = new ArrayList<>();
            Iterator<Map.Entry<UUID, PlayerQuestEntry>> it = act.entrySet().iterator();
            while (it.hasNext()) {
                PlayerQuestEntry entry = it.next().getValue();
                if (entry == null) {
                    it.remove();
                    continue;
                }
                boolean matchOldId = oldInstanceIds != null && oldInstanceIds.contains(entry.instanceId);
                boolean matchBoard = entry.belongsToBoard(dimId, boardPos);
                boolean expired = entry.isExpired(nowEpochMs);
                if (matchOldId || matchBoard || expired) {
                    it.remove();
                    removed.add(entry);
                }
            }
            if (!removed.isEmpty()) {
                totalRemoved += removed.size();
                notifyExpired(server, playerId, removed);
            }
        }
        if (totalRemoved > 0) {
            markDirty();
        }
        return totalRemoved;
    }

    private static void notifyExpired(MinecraftServer server, UUID playerId, List<PlayerQuestEntry> removed) {
        if (server == null || removed.isEmpty()) return;
        ServerPlayerEntity online = server.getPlayerManager().getPlayer(playerId);
        if (online == null) return;
        for (PlayerQuestEntry e : removed) {
            online.sendMessage(
                    Text.literal("[Bảng Nhiệm Vụ] ").formatted(Formatting.GOLD)
                            .append(Text.literal("Nhiệm vụ \"" + e.title + "\" đã hết hạn sau lần làm mới bảng và đã bị hủy.")
                                    .formatted(Formatting.RED)),
                    false
            );
        }
    }

    @Override
    public NbtCompound writeNbt(NbtCompound nbt) {
        NbtList playersList = new NbtList();
        Set<UUID> allPlayers = new HashSet<>();
        allPlayers.addAll(activeByPlayer.keySet());
        allPlayers.addAll(completedByPlayer.keySet());

        for (UUID pid : allPlayers) {
            NbtCompound pTag = new NbtCompound();
            pTag.putUuid("uuid", pid);

            NbtList activeList = new NbtList();
            Map<UUID, PlayerQuestEntry> act = activeByPlayer.get(pid);
            if (act != null) {
                for (PlayerQuestEntry entry : act.values()) {
                    activeList.add(entry.toNbt());
                }
            }
            pTag.put("active", activeList);

            NbtList compList = new NbtList();
            Set<UUID> comp = completedByPlayer.get(pid);
            if (comp != null) {
                for (UUID cid : comp) {
                    compList.add(NbtString.of(cid.toString()));
                }
            }
            pTag.put("completed", compList);

            playersList.add(pTag);
        }
        nbt.put("players", playersList);
        return nbt;
    }

    public static PlayerQuestState fromNbt(NbtCompound nbt) {
        PlayerQuestState state = new PlayerQuestState();
        NbtList playersList = nbt.getList("players", NbtElement.COMPOUND_TYPE);
        for (int i = 0; i < playersList.size(); i++) {
            NbtCompound pTag = playersList.getCompound(i);
            if (!pTag.containsUuid("uuid")) continue;
            UUID pid = pTag.getUuid("uuid");

            NbtList activeList = pTag.getList("active", NbtElement.COMPOUND_TYPE);
            Map<UUID, PlayerQuestEntry> act = new LinkedHashMap<>();
            for (int j = 0; j < activeList.size(); j++) {
                PlayerQuestEntry entry = PlayerQuestEntry.fromNbt(activeList.getCompound(j));
                act.put(entry.instanceId, entry);
            }
            state.activeByPlayer.put(pid, act);

            NbtList compList = pTag.getList("completed", NbtElement.STRING_TYPE);
            Set<UUID> comp = new HashSet<>();
            for (int j = 0; j < compList.size(); j++) {
                try {
                    comp.add(UUID.fromString(compList.getString(j)));
                } catch (IllegalArgumentException ignored) {
                }
            }
            state.completedByPlayer.put(pid, comp);
        }
        return state;
    }
}
