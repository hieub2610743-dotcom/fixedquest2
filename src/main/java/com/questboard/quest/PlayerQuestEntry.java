package com.questboard.quest;

import net.minecraft.nbt.NbtCompound;
import net.minecraft.nbt.NbtElement;
import net.minecraft.nbt.NbtInt;
import net.minecraft.nbt.NbtList;
import net.minecraft.util.math.BlockPos;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

public class PlayerQuestEntry {
    public UUID instanceId;
    public String questId;
    public String title;
    public QuestCategory category;
    public QuestRank rank;

    public List<Integer> slayProgress = new ArrayList<>();
    public boolean riddleSolved = false;
    public int quizStep = 0;
    public int attemptsUsed = 0;
    public boolean biomeReached = false;

    public String cipherWord = "";
    public String plainWord = "";
    public int shift = 0;

    // Theo dõi hạn sử dụng và bảng nhiệm vụ gốc
    public long expiresAtEpochMs = 0L;
    public String boardDimId = "";
    public boolean hasBoardPos = false;
    public BlockPos boardPos = BlockPos.ORIGIN;

    public PlayerQuestEntry() {
        this.instanceId = UUID.randomUUID();
        this.questId = "";
        this.title = "";
        this.category = QuestCategory.SLAY;
        this.rank = QuestRank.D;
    }

    public static PlayerQuestEntry create(QuestInstance inst, QuestDefinition def,
                                          String boardDimId, BlockPos boardPos, long expiresAtEpochMs) {
        PlayerQuestEntry e = new PlayerQuestEntry();
        e.instanceId = inst.instanceId;
        e.questId = def.id;
        e.title = def.title;
        e.category = def.getCategoryEnum();
        e.rank = def.getRankEnum();
        if (def.slayTargets != null) {
            for (int i = 0; i < def.slayTargets.size(); i++) {
                e.slayProgress.add(0);
            }
        }
        e.cipherWord = inst.dynamicCipherWord;
        e.plainWord = inst.dynamicPlainWord;
        e.shift = inst.dynamicShift;
        e.expiresAtEpochMs = expiresAtEpochMs;
        e.boardDimId = boardDimId == null ? "" : boardDimId;
        if (boardPos != null && !e.boardDimId.isEmpty()) {
            e.hasBoardPos = true;
            e.boardPos = boardPos.toImmutable();
        }
        return e;
    }

    public boolean isExpired(long nowEpochMs) {
        return expiresAtEpochMs <= 0L || nowEpochMs >= expiresAtEpochMs;
    }

    public boolean belongsToBoard(String dimId, BlockPos pos) {
        if (!hasBoardPos || dimId == null || pos == null) return false;
        return boardDimId.equals(dimId) && boardPos.equals(pos);
    }

    public NbtCompound toNbt() {
        NbtCompound nbt = new NbtCompound();
        nbt.putUuid("instanceId", instanceId);
        nbt.putString("questId", questId);
        nbt.putString("title", title);
        nbt.putString("category", category.name());
        nbt.putString("rank", rank.name());
        NbtList list = new NbtList();
        for (int p : slayProgress) {
            list.add(NbtInt.of(p));
        }
        nbt.put("slayProgress", list);
        nbt.putBoolean("riddleSolved", riddleSolved);
        nbt.putInt("quizStep", quizStep);
        nbt.putInt("attemptsUsed", attemptsUsed);
        nbt.putBoolean("biomeReached", biomeReached);
        nbt.putString("cipher", cipherWord);
        nbt.putString("plain", plainWord);
        nbt.putInt("shift", shift);
        nbt.putLong("expiresAt", expiresAtEpochMs);
        nbt.putString("boardDim", boardDimId == null ? "" : boardDimId);
        nbt.putBoolean("hasBoardPos", hasBoardPos);
        if (hasBoardPos && boardPos != null) {
            nbt.putLong("boardPos", boardPos.asLong());
        }
        return nbt;
    }

    public static PlayerQuestEntry fromNbt(NbtCompound nbt) {
        PlayerQuestEntry e = new PlayerQuestEntry();
        if (nbt.containsUuid("instanceId")) e.instanceId = nbt.getUuid("instanceId");
        e.questId = nbt.getString("questId");
        e.title = nbt.getString("title");
        e.category = QuestCategory.fromString(nbt.getString("category"));
        e.rank = QuestRank.fromString(nbt.getString("rank"));
        NbtList list = nbt.getList("slayProgress", NbtElement.INT_TYPE);
        for (int i = 0; i < list.size(); i++) {
            e.slayProgress.add(list.getInt(i));
        }
        e.riddleSolved = nbt.getBoolean("riddleSolved");
        e.quizStep = nbt.getInt("quizStep");
        e.attemptsUsed = nbt.getInt("attemptsUsed");
        e.biomeReached = nbt.getBoolean("biomeReached");
        e.cipherWord = nbt.getString("cipher");
        e.plainWord = nbt.getString("plain");
        e.shift = nbt.getInt("shift");
        // Quest từ save cũ chưa có expiresAt sẽ mặc định = 0L và tự bị dọn sạch
        e.expiresAtEpochMs = nbt.contains("expiresAt", NbtElement.LONG_TYPE) ? nbt.getLong("expiresAt") : 0L;
        e.boardDimId = nbt.getString("boardDim");
        e.hasBoardPos = nbt.getBoolean("hasBoardPos") && nbt.contains("boardPos", NbtElement.LONG_TYPE);
        e.boardPos = e.hasBoardPos ? BlockPos.fromLong(nbt.getLong("boardPos")) : BlockPos.ORIGIN;
        return e;
    }
}
