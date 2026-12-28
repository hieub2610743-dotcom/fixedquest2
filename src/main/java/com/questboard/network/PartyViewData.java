package com.questboard.network;

import net.minecraft.network.PacketByteBuf;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

public class PartyViewData {
    public enum Action {
        CREATE,
        INVITE,
        ACCEPT_INVITE,
        DENY_INVITE,
        LEAVE,
        KICK,
        PROMOTE,
        DISBAND,
        REFRESH
    }

    public static class MemberView {
        public UUID uuid = new UUID(0L, 0L);
        public String name = "";
        public boolean leader = false;
        public boolean online = false;
        public boolean self = false;

        public MemberView() {}

        public MemberView(UUID uuid, String name, boolean leader, boolean online, boolean self) {
            this.uuid = uuid;
            this.name = name;
            this.leader = leader;
            this.online = online;
            this.self = self;
        }
    }

    public static class InviteView {
        public UUID partyId = new UUID(0L, 0L);
        public String inviterName = "";
        public int memberCount = 1;
        public int maxSize = 6;
        public int remainingSeconds = 60;

        public InviteView() {}

        public InviteView(UUID partyId, String inviterName, int memberCount, int maxSize, int remainingSeconds) {
            this.partyId = partyId;
            this.inviterName = inviterName;
            this.memberCount = memberCount;
            this.maxSize = maxSize;
            this.remainingSeconds = remainingSeconds;
        }
    }

    public static class OnlinePlayerView {
        public UUID uuid = new UUID(0L, 0L);
        public String name = "";
        public boolean alreadyInvited = false;

        public OnlinePlayerView() {}

        public OnlinePlayerView(UUID uuid, String name, boolean alreadyInvited) {
            this.uuid = uuid;
            this.name = name;
            this.alreadyInvited = alreadyInvited;
        }
    }

    public boolean forceOpen = false;
    public boolean inParty = false;
    public boolean isLeader = false;
    public UUID partyId = new UUID(0L, 0L);
    public String leaderName = "";
    public int maxPartySize = 6;
    public int onlineCount = 0;
    public String feedbackMessage = "";
    public boolean feedbackError = false;
    public List<MemberView> members = new ArrayList<>();
    public List<InviteView> pendingInvites = new ArrayList<>();
    public List<OnlinePlayerView> availablePlayers = new ArrayList<>();

    public void write(PacketByteBuf buf) {
        buf.writeBoolean(forceOpen);
        buf.writeBoolean(inParty);
        buf.writeBoolean(isLeader);
        buf.writeUuid(partyId);
        buf.writeString(leaderName == null ? "" : leaderName);
        buf.writeInt(maxPartySize);
        buf.writeInt(onlineCount);
        buf.writeString(feedbackMessage == null ? "" : feedbackMessage);
        buf.writeBoolean(feedbackError);

        buf.writeVarInt(members.size());
        for (MemberView m : members) {
            buf.writeUuid(m.uuid);
            buf.writeString(m.name);
            buf.writeBoolean(m.leader);
            buf.writeBoolean(m.online);
            buf.writeBoolean(m.self);
        }

        buf.writeVarInt(pendingInvites.size());
        for (InviteView inv : pendingInvites) {
            buf.writeUuid(inv.partyId);
            buf.writeString(inv.inviterName);
            buf.writeInt(inv.memberCount);
            buf.writeInt(inv.maxSize);
            buf.writeInt(inv.remainingSeconds);
        }

        buf.writeVarInt(availablePlayers.size());
        for (OnlinePlayerView op : availablePlayers) {
            buf.writeUuid(op.uuid);
            buf.writeString(op.name);
            buf.writeBoolean(op.alreadyInvited);
        }
    }

    public static PartyViewData read(PacketByteBuf buf) {
        PartyViewData data = new PartyViewData();
        data.forceOpen = buf.readBoolean();
        data.inParty = buf.readBoolean();
        data.isLeader = buf.readBoolean();
        data.partyId = buf.readUuid();
        data.leaderName = buf.readString();
        data.maxPartySize = buf.readInt();
        data.onlineCount = buf.readInt();
        data.feedbackMessage = buf.readString();
        data.feedbackError = buf.readBoolean();

        int mCount = buf.readVarInt();
        for (int i = 0; i < mCount; i++) {
            data.members.add(new MemberView(
                    buf.readUuid(),
                    buf.readString(),
                    buf.readBoolean(),
                    buf.readBoolean(),
                    buf.readBoolean()
            ));
        }

        int iCount = buf.readVarInt();
        for (int i = 0; i < iCount; i++) {
            data.pendingInvites.add(new InviteView(
                    buf.readUuid(),
                    buf.readString(),
                    buf.readInt(),
                    buf.readInt(),
                    buf.readInt()
            ));
        }

        int oCount = buf.readVarInt();
        for (int i = 0; i < oCount; i++) {
            data.availablePlayers.add(new OnlinePlayerView(
                    buf.readUuid(),
                    buf.readString(),
                    buf.readBoolean()
            ));
        }

        return data;
    }
}
