package com.questboard.quest;

import net.minecraft.nbt.NbtCompound;
import net.minecraft.nbt.NbtElement;
import net.minecraft.nbt.NbtList;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.PersistentState;

import java.util.*;

public class PartyState extends PersistentState {
    public static final String STATE_KEY = "noticeboardquests_parties";
    public static final long INVITE_TIMEOUT_MS = 60_000L;

    public static class Party {
        public final UUID partyId;
        public UUID leaderId;
        public final LinkedHashSet<UUID> members = new LinkedHashSet<>();

        public Party(UUID partyId, UUID leaderId) {
            this.partyId = partyId;
            this.leaderId = leaderId;
            this.members.add(leaderId);
        }
    }

    public static class PendingInvite {
        public final UUID partyId;
        public final UUID inviterId;
        public final String inviterName;
        public final long expiresAtMs;

        public PendingInvite(UUID partyId, UUID inviterId, String inviterName, long expiresAtMs) {
            this.partyId = partyId;
            this.inviterId = inviterId;
            this.inviterName = inviterName;
            this.expiresAtMs = expiresAtMs;
        }
    }

    private final Map<UUID, Party> partyById = new LinkedHashMap<>();
    private final Map<UUID, UUID> playerToParty = new HashMap<>();
    private final Map<UUID, Map<UUID, PendingInvite>> invitesByTarget = new HashMap<>();

    public static PartyState get(MinecraftServer server) {
        return server.getOverworld().getPersistentStateManager()
                .getOrCreate(PartyState::fromNbt, PartyState::new, STATE_KEY);
    }

    public static PartyState fromNbt(NbtCompound nbt) {
        PartyState state = new PartyState();
        NbtList list = nbt.getList("parties", NbtElement.COMPOUND_TYPE);
        for (int i = 0; i < list.size(); i++) {
            NbtCompound pTag = list.getCompound(i);
            if (!pTag.containsUuid("partyId") || !pTag.containsUuid("leaderId")) continue;
            UUID partyId = pTag.getUuid("partyId");
            UUID leaderId = pTag.getUuid("leaderId");
            Party party = new Party(partyId, leaderId);

            party.members.clear();
            NbtList mList = pTag.getList("members", NbtElement.COMPOUND_TYPE);
            for (int j = 0; j < mList.size(); j++) {
                NbtCompound mTag = mList.getCompound(j);
                if (mTag.containsUuid("id")) {
                    party.members.add(mTag.getUuid("id"));
                }
            }
            if (party.members.isEmpty()) continue;
            if (!party.members.contains(party.leaderId)) {
                party.leaderId = party.members.iterator().next();
            }

            state.partyById.put(partyId, party);
            for (UUID mid : party.members) {
                state.playerToParty.put(mid, partyId);
            }
        }
        return state;
    }

    @Override
    public NbtCompound writeNbt(NbtCompound nbt) {
        NbtList list = new NbtList();
        for (Party party : partyById.values()) {
            if (party.members.isEmpty()) continue;
            NbtCompound pTag = new NbtCompound();
            pTag.putUuid("partyId", party.partyId);
            pTag.putUuid("leaderId", party.leaderId);

            NbtList mList = new NbtList();
            for (UUID mid : party.members) {
                NbtCompound mTag = new NbtCompound();
                mTag.putUuid("id", mid);
                mList.add(mTag);
            }
            pTag.put("members", mList);
            list.add(pTag);
        }
        nbt.put("parties", list);
        return nbt;
    }

    public Party getPartyById(UUID partyId) {
        return partyId == null ? null : partyById.get(partyId);
    }

    public Party getPartyOf(UUID playerId) {
        if (playerId == null) return null;
        UUID pid = playerToParty.get(playerId);
        return pid == null ? null : partyById.get(pid);
    }

    public boolean isInParty(UUID playerId) {
        return getPartyOf(playerId) != null;
    }

    public boolean isLeader(UUID playerId) {
        Party p = getPartyOf(playerId);
        return p != null && p.leaderId.equals(playerId);
    }

    public Party createParty(UUID leaderId) {
        if (isInParty(leaderId)) return null;
        Party party = new Party(UUID.randomUUID(), leaderId);
        partyById.put(party.partyId, party);
        playerToParty.put(leaderId, party.partyId);
        clearAllInvitesForPlayer(leaderId);
        markDirty();
        return party;
    }

    public void addMember(Party party, UUID playerId) {
        party.members.add(playerId);
        playerToParty.put(playerId, party.partyId);
        clearAllInvitesForPlayer(playerId);
        markDirty();
    }

    public boolean removeMember(Party party, UUID playerId) {
        party.members.remove(playerId);
        playerToParty.remove(playerId);
        if (party.members.isEmpty()) {
            partyById.remove(party.partyId);
            removeInvitesForParty(party.partyId);
            markDirty();
            return true;
        }
        if (party.leaderId.equals(playerId)) {
            party.leaderId = party.members.iterator().next();
        }
        markDirty();
        return false;
    }

    public boolean promoteLeader(Party party, UUID newLeaderId) {
        if (!party.members.contains(newLeaderId)) return false;
        party.leaderId = newLeaderId;
        markDirty();
        return true;
    }

    public void disbandParty(Party party) {
        for (UUID mid : party.members) {
            playerToParty.remove(mid);
        }
        party.members.clear();
        partyById.remove(party.partyId);
        removeInvitesForParty(party.partyId);
        markDirty();
    }

    public void invite(UUID targetId, Party party, UUID inviterId, String inviterName, long nowMs) {
        invitesByTarget
                .computeIfAbsent(targetId, k -> new LinkedHashMap<>())
                .put(party.partyId, new PendingInvite(party.partyId, inviterId, inviterName, nowMs + INVITE_TIMEOUT_MS));
    }

    public void pruneExpiredInvites(long nowMs) {
        Iterator<Map.Entry<UUID, Map<UUID, PendingInvite>>> outerIt = invitesByTarget.entrySet().iterator();
        while (outerIt.hasNext()) {
            Map<UUID, PendingInvite> map = outerIt.next().getValue();
            map.entrySet().removeIf(e ->
                    e.getValue().expiresAtMs <= nowMs || !partyById.containsKey(e.getKey()));
            if (map.isEmpty()) {
                outerIt.remove();
            }
        }
    }

    public List<PendingInvite> getInvitesFor(UUID targetId, long nowMs) {
        pruneExpiredInvites(nowMs);
        Map<UUID, PendingInvite> map = invitesByTarget.get(targetId);
        if (map == null || map.isEmpty()) return Collections.emptyList();
        return new ArrayList<>(map.values());
    }

    public PendingInvite getInvite(UUID targetId, UUID partyId, long nowMs) {
        pruneExpiredInvites(nowMs);
        Map<UUID, PendingInvite> map = invitesByTarget.get(targetId);
        return map == null ? null : map.get(partyId);
    }

    public boolean hasPendingInvite(UUID targetId, UUID partyId, long nowMs) {
        return getInvite(targetId, partyId, nowMs) != null;
    }

    public void removeInvite(UUID targetId, UUID partyId) {
        Map<UUID, PendingInvite> map = invitesByTarget.get(targetId);
        if (map != null) {
            map.remove(partyId);
            if (map.isEmpty()) {
                invitesByTarget.remove(targetId);
            }
        }
    }

    public void clearAllInvitesForPlayer(UUID targetId) {
        invitesByTarget.remove(targetId);
    }

    public void removeInvitesForParty(UUID partyId) {
        Iterator<Map.Entry<UUID, Map<UUID, PendingInvite>>> it = invitesByTarget.entrySet().iterator();
        while (it.hasNext()) {
            Map<UUID, PendingInvite> map = it.next().getValue();
            map.remove(partyId);
            if (map.isEmpty()) it.remove();
        }
    }
}
