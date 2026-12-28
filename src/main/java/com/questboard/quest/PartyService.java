package com.questboard.quest;

import com.mojang.authlib.GameProfile;
import com.questboard.network.PartyViewData;
import com.questboard.network.QuestNetworking;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvents;
import net.minecraft.text.Text;
import net.minecraft.util.UserCache;

import java.util.*;

public class PartyService {

    public static String resolvePlayerName(MinecraftServer server, UUID uuid) {
        ServerPlayerEntity online = server.getPlayerManager().getPlayer(uuid);
        if (online != null) {
            return online.getGameProfile().getName();
        }
        UserCache cache = server.getUserCache();
        if (cache != null) {
            Optional<GameProfile> profile = cache.getByUuid(uuid);
            if (profile.isPresent() && profile.get().getName() != null) {
                return profile.get().getName();
            }
        }
        String raw = uuid.toString();
        return raw.length() >= 8 ? raw.substring(0, 8) : raw;
    }

    public static PartyViewData buildPartyView(ServerPlayerEntity viewer, boolean forceOpen,
                                               String feedback, boolean feedbackError) {
        MinecraftServer server = viewer.getServer();
        PartyViewData dto = new PartyViewData();
        dto.forceOpen = forceOpen;
        dto.feedbackMessage = feedback == null ? "" : feedback;
        dto.feedbackError = feedbackError;
        dto.maxPartySize = QuestConfig.get().getMaxPartySize();

        if (server == null) return dto;

        PartyState state = PartyState.get(server);
        long now = System.currentTimeMillis();
        state.pruneExpiredInvites(now);

        PartyState.Party party = state.getPartyOf(viewer.getUuid());
        if (party != null) {
            dto.inParty = true;
            dto.isLeader = party.leaderId.equals(viewer.getUuid());
            dto.partyId = party.partyId;
            dto.leaderName = resolvePlayerName(server, party.leaderId);

            int onlineCount = 0;
            for (UUID mid : party.members) {
                boolean isOnline = server.getPlayerManager().getPlayer(mid) != null;
                if (isOnline) onlineCount++;
                dto.members.add(new PartyViewData.MemberView(
                        mid,
                        resolvePlayerName(server, mid),
                        mid.equals(party.leaderId),
                        isOnline,
                        mid.equals(viewer.getUuid())
                ));
            }
            dto.onlineCount = onlineCount;
            dto.members.sort((a, b) -> {
                if (a.leader != b.leader) return a.leader ? -1 : 1;
                if (a.online != b.online) return a.online ? -1 : 1;
                return a.name.compareToIgnoreCase(b.name);
            });

            if (dto.isLeader) {
                for (ServerPlayerEntity other : server.getPlayerManager().getPlayerList()) {
                    UUID oid = other.getUuid();
                    if (oid.equals(viewer.getUuid())) continue;
                    if (state.isInParty(oid)) continue;
                    boolean invited = state.hasPendingInvite(oid, party.partyId, now);
                    dto.availablePlayers.add(new PartyViewData.OnlinePlayerView(
                            oid,
                            other.getGameProfile().getName(),
                            invited
                    ));
                }
                dto.availablePlayers.sort((a, b) -> {
                    if (a.alreadyInvited != b.alreadyInvited) return a.alreadyInvited ? -1 : 1;
                    return a.name.compareToIgnoreCase(b.name);
                });
            }
        } else {
            List<PartyState.PendingInvite> invites = state.getInvitesFor(viewer.getUuid(), now);
            for (PartyState.PendingInvite inv : invites) {
                PartyState.Party targetParty = state.getPartyById(inv.partyId);
                if (targetParty == null) continue;
                int remSec = (int) Math.max(1L, (inv.expiresAtMs - now + 999L) / 1000L);
                dto.pendingInvites.add(new PartyViewData.InviteView(
                        inv.partyId,
                        inv.inviterName,
                        targetParty.members.size(),
                        dto.maxPartySize,
                        remSec
                ));
            }
        }
        return dto;
    }

    public static void handleAction(ServerPlayerEntity actor, PartyViewData.Action action, UUID targetUuid) {
        MinecraftServer server = actor.getServer();
        if (server == null) return;

        PartyState state = PartyState.get(server);
        long now = System.currentTimeMillis();
        state.pruneExpiredInvites(now);
        UUID actorId = actor.getUuid();
        String actorName = actor.getGameProfile().getName();
        int maxSize = QuestConfig.get().getMaxPartySize();

        switch (action) {
            case REFRESH -> QuestNetworking.sendPartyView(actor, false, "", false);

            case CREATE -> {
                if (state.isInParty(actorId)) {
                    QuestNetworking.sendPartyView(actor, false, "Bạn đã ở trong một Party rồi.", true);
                    return;
                }
                state.createParty(actorId);
                QuestNetworking.sendPartyView(actor, false, "Đã tạo Party mới!", false);
            }

            case INVITE -> {
                PartyState.Party party = state.getPartyOf(actorId);
                if (party == null) {
                    QuestNetworking.sendPartyView(actor, false, "Bạn chưa có Party để mời người khác.", true);
                    return;
                }
                if (!party.leaderId.equals(actorId)) {
                    QuestNetworking.sendPartyView(actor, false, "Chỉ Đội trưởng mới có thể mời thành viên.", true);
                    return;
                }
                if (party.members.size() >= maxSize) {
                    QuestNetworking.sendPartyView(actor, false, "Party đã đạt tối đa " + maxSize + " thành viên.", true);
                    return;
                }
                if (targetUuid.equals(actorId)) {
                    QuestNetworking.sendPartyView(actor, false, "Không thể tự mời chính mình.", true);
                    return;
                }
                ServerPlayerEntity target = server.getPlayerManager().getPlayer(targetUuid);
                if (target == null) {
                    QuestNetworking.sendPartyView(actor, false, "Người chơi này hiện không online.", true);
                    return;
                }
                if (state.isInParty(targetUuid)) {
                    QuestNetworking.sendPartyView(actor, false, target.getGameProfile().getName() + " đã ở trong Party khác.", true);
                    return;
                }
                state.invite(targetUuid, party, actorId, actorName, now);
                target.sendMessage(Text.literal("§6[Party] §e" + actorName + " §fđã mời bạn vào tổ đội! Mở UI Party (mặc định §a[O]§f hoặc nút §aParty§f trên bảng) để chấp nhận."), false);
                target.getWorld().playSound(null, target.getBlockPos(), SoundEvents.ENTITY_EXPERIENCE_ORB_PICKUP, SoundCategory.PLAYERS, 0.6f, 1.25f);
                QuestNetworking.sendPartyView(target, false, "", false);
                QuestNetworking.sendPartyView(actor, false, "Đã gửi lời mời tới " + target.getGameProfile().getName() + "!", false);
            }

            case ACCEPT_INVITE -> {
                if (state.isInParty(actorId)) {
                    QuestNetworking.sendPartyView(actor, false, "Hãy rời Party hiện tại trước khi chấp nhận lời mời mới.", true);
                    return;
                }
                PartyState.PendingInvite inv = state.getInvite(actorId, targetUuid, now);
                if (inv == null) {
                    QuestNetworking.sendPartyView(actor, false, "Lời mời đã hết hạn hoặc không còn tồn tại.", true);
                    return;
                }
                PartyState.Party party = state.getPartyById(inv.partyId);
                if (party == null) {
                    state.removeInvite(actorId, targetUuid);
                    QuestNetworking.sendPartyView(actor, false, "Party đó đã bị giải tán.", true);
                    return;
                }
                if (party.members.size() >= maxSize) {
                    state.removeInvite(actorId, targetUuid);
                    QuestNetworking.sendPartyView(actor, false, "Party đã đủ " + maxSize + " thành viên.", true);
                    return;
                }
                state.addMember(party, actorId);
                broadcastPartyChat(server, party.members, actorId, "§a[Party] §f" + actorName + " đã tham gia tổ đội!");
                notifyMembersLive(server, party.members, actorId);
                QuestNetworking.sendPartyView(actor, false, "Đã tham gia Party của " + resolvePlayerName(server, party.leaderId) + "!", false);
            }

            case DENY_INVITE -> {
                state.removeInvite(actorId, targetUuid);
                QuestNetworking.sendPartyView(actor, false, "Đã từ chối lời mời.", false);
            }

            case LEAVE -> {
                PartyState.Party party = state.getPartyOf(actorId);
                if (party == null) {
                    QuestNetworking.sendPartyView(actor, false, "Bạn hiện không ở trong Party nào.", true);
                    return;
                }
                List<UUID> remaining = new ArrayList<>(party.members);
                remaining.remove(actorId);
                UUID oldLeader = party.leaderId;
                boolean disbanded = state.removeMember(party, actorId);
                if (!disbanded) {
                    broadcastPartyChat(server, remaining, null, "§e[Party] §f" + actorName + " đã rời khỏi tổ đội.");
                    if (oldLeader.equals(actorId)) {
                        String newLeaderName = resolvePlayerName(server, party.leaderId);
                        broadcastPartyChat(server, remaining, null, "§6[Party] §e" + newLeaderName + " §fđã trở thành Đội trưởng mới!");
                    }
                    notifyMembersLive(server, remaining, null);
                }
                QuestNetworking.sendPartyView(actor, false, "Đã rời khỏi Party.", false);
            }

            case KICK -> {
                PartyState.Party party = state.getPartyOf(actorId);
                if (party == null || !party.leaderId.equals(actorId)) {
                    QuestNetworking.sendPartyView(actor, false, "Chỉ Đội trưởng mới có thể đuổi thành viên.", true);
                    return;
                }
                if (targetUuid.equals(actorId) || !party.members.contains(targetUuid)) {
                    QuestNetworking.sendPartyView(actor, false, "Thành viên không hợp lệ.", true);
                    return;
                }
                String kickedName = resolvePlayerName(server, targetUuid);
                state.removeMember(party, targetUuid);
                ServerPlayerEntity kicked = server.getPlayerManager().getPlayer(targetUuid);
                if (kicked != null) {
                    kicked.sendMessage(Text.literal("§c[Party] §fBạn đã bị đuổi khỏi tổ đội bởi " + actorName + "."), false);
                    QuestNetworking.sendPartyView(kicked, false, "Bạn đã bị đuổi khỏi Party.", true);
                }
                broadcastPartyChat(server, party.members, actorId, "§e[Party] §f" + kickedName + " đã bị đuổi khỏi tổ đội.");
                notifyMembersLive(server, party.members, actorId);
                QuestNetworking.sendPartyView(actor, false, "Đã đuổi " + kickedName + " khỏi Party.", false);
            }

            case PROMOTE -> {
                PartyState.Party party = state.getPartyOf(actorId);
                if (party == null || !party.leaderId.equals(actorId)) {
                    QuestNetworking.sendPartyView(actor, false, "Chỉ Đội trưởng mới có thể chuyển quyền.", true);
                    return;
                }
                if (targetUuid.equals(actorId) || !party.members.contains(targetUuid)) {
                    QuestNetworking.sendPartyView(actor, false, "Thành viên không hợp lệ.", true);
                    return;
                }
                if (state.promoteLeader(party, targetUuid)) {
                    String newLeaderName = resolvePlayerName(server, targetUuid);
                    broadcastPartyChat(server, party.members, actorId, "§6[Party] §e" + newLeaderName + " §fđã được phong làm Đội trưởng!");
                    notifyMembersLive(server, party.members, actorId);
                    QuestNetworking.sendPartyView(actor, false, "Đã chuyển quyền Đội trưởng cho " + newLeaderName + ".", false);
                }
            }

            case DISBAND -> {
                PartyState.Party party = state.getPartyOf(actorId);
                if (party == null || !party.leaderId.equals(actorId)) {
                    QuestNetworking.sendPartyView(actor, false, "Chỉ Đội trưởng mới có thể giải tán Party.", true);
                    return;
                }
                List<UUID> former = new ArrayList<>(party.members);
                former.remove(actorId);
                state.disbandParty(party);
                broadcastPartyChat(server, former, null, "§c[Party] §fTổ đội đã được giải tán bởi " + actorName + ".");
                for (UUID mid : former) {
                    ServerPlayerEntity mp = server.getPlayerManager().getPlayer(mid);
                    if (mp != null) {
                        QuestNetworking.sendPartyView(mp, false, "Party đã bị giải tán.", true);
                    }
                }
                QuestNetworking.sendPartyView(actor, false, "Đã giải tán Party.", false);
            }
        }
    }

    public static void notifyMembersLive(MinecraftServer server, Collection<UUID> memberIds, UUID excludeUuid) {
        for (UUID mid : memberIds) {
            if (excludeUuid != null && excludeUuid.equals(mid)) continue;
            ServerPlayerEntity p = server.getPlayerManager().getPlayer(mid);
            if (p != null) {
                QuestNetworking.sendPartyView(p, false, "", false);
            }
        }
    }

    private static void broadcastPartyChat(MinecraftServer server, Collection<UUID> memberIds, UUID excludeUuid, String msg) {
        Text text = Text.literal(msg);
        for (UUID mid : memberIds) {
            if (excludeUuid != null && excludeUuid.equals(mid)) continue;
            ServerPlayerEntity p = server.getPlayerManager().getPlayer(mid);
            if (p != null) {
                p.sendMessage(text, false);
            }
        }
    }
}
