package com.questboard.block;

import com.questboard.quest.PlayerQuestState;
import com.questboard.quest.QuestConfig;
import com.questboard.quest.QuestInstance;
import com.questboard.quest.QuestRegistry;
import net.minecraft.block.Block;
import net.minecraft.block.BlockState;
import net.minecraft.block.entity.BlockEntity;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.nbt.NbtElement;
import net.minecraft.nbt.NbtList;
import net.minecraft.network.listener.ClientPlayPacketListener;
import net.minecraft.network.packet.Packet;
import net.minecraft.network.packet.s2c.play.BlockEntityUpdateS2CPacket;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;
import java.util.UUID;

public class NoticeBoardBlockEntity extends BlockEntity {
    private final List<QuestInstance> quests = new ArrayList<>();
    private long nextResetEpochMs = 0L;
    private int tickCounter = 0;

    public NoticeBoardBlockEntity(BlockPos pos, BlockState state) {
        super(ModBlocks.NOTICE_BOARD_BE, pos, state);
    }

    public List<QuestInstance> getQuests() {
        return quests;
    }

    public long getNextResetEpochMs() {
        return nextResetEpochMs;
    }

    public void checkResetIfNeeded() {
        if (world == null || world.isClient) return;
        long now = System.currentTimeMillis();
        if (quests.isEmpty() || nextResetEpochMs <= 0L || now >= nextResetEpochMs) {
            rollNewQuestsAndPurge();
        }
    }

    public void rollNewQuests() {
        rollNewQuestsAndPurge();
    }

    public int rollNewQuestsAndPurge() {
        long now = System.currentTimeMillis();
        Set<UUID> oldIds = new HashSet<>();
        for (QuestInstance q : quests) {
            if (q != null && q.instanceId != null) {
                oldIds.add(q.instanceId);
            }
        }

        Random rng = new Random(System.nanoTime() ^ pos.asLong());
        quests.clear();
        quests.addAll(QuestRegistry.rollBoardQuests(rng));
        nextResetEpochMs = now + QuestConfig.get().getResetDurationMs();
        markDirty();

        int removed = 0;
        if (world instanceof ServerWorld serverWorld) {
            String dimId = serverWorld.getRegistryKey().getValue().toString();
            removed = PlayerQuestState.get(serverWorld.getServer())
                    .purgeForBoard(serverWorld.getServer(), dimId, pos, oldIds, now);
            serverWorld.updateListeners(pos, getCachedState(), getCachedState(), Block.NOTIFY_ALL);
        }
        return removed;
    }

    public static void serverTick(World world, BlockPos pos, BlockState state, NoticeBoardBlockEntity be) {
        if (world.isClient) return;
        be.tickCounter++;
        if (be.tickCounter >= 20) {
            be.tickCounter = 0;
            be.checkResetIfNeeded();
        }
    }

    @Override
    protected void writeNbt(NbtCompound nbt) {
        super.writeNbt(nbt);
        nbt.putLong("nextResetEpochMs", nextResetEpochMs);
        NbtList list = new NbtList();
        for (QuestInstance inst : quests) {
            list.add(inst.toNbt());
        }
        nbt.put("quests", list);
    }

    @Override
    public void readNbt(NbtCompound nbt) {
        super.readNbt(nbt);
        nextResetEpochMs = nbt.getLong("nextResetEpochMs");
        quests.clear();
        NbtList list = nbt.getList("quests", NbtElement.COMPOUND_TYPE);
        for (int i = 0; i < list.size(); i++) {
            quests.add(QuestInstance.fromNbt(list.getCompound(i)));
        }
    }

    @Override
    public NbtCompound toInitialChunkDataNbt() {
        return createNbt();
    }

    @Nullable
    @Override
    public Packet<ClientPlayPacketListener> toUpdatePacket() {
        return BlockEntityUpdateS2CPacket.create(this);
    }
}
