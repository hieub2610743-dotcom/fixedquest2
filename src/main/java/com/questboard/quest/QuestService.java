package com.questboard.quest;

import com.questboard.block.NoticeBoardBlockEntity;
import com.questboard.network.BoardViewData;
import net.minecraft.entity.EntityType;
import net.minecraft.entity.LivingEntity;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.registry.Registries;
import net.minecraft.registry.RegistryKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvents;
import net.minecraft.text.Text;
import net.minecraft.util.Formatting;
import net.minecraft.util.Identifier;
import net.minecraft.world.biome.Biome;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Random;
import java.util.Set;
import java.util.UUID;

public class QuestService {
    public static final Identifier COPPER_COIN_ID = new Identifier("smp_currency", "copper_coin");
    public static final Identifier SILVER_COIN_ID = new Identifier("smp_currency", "silver_coin");
    public static final Identifier GOLD_COIN_ID = new Identifier("smp_currency", "gold_coin");
    public static final Identifier PLATINUM_COIN_ID = new Identifier("smp_currency", "platinum_coin");

    // true = thu hồi di vật khi trả nhiệm vụ; đổi false nếu muốn giữ lại trong túi
    private static final boolean CONSUME_RELIC_ON_TURN_IN = true;

    public static int ensureCoinReward(NoticeBoardBlockEntity board, QuestInstance inst) {
        if (inst.hasCoinReward()) return inst.coinReward;
        inst.rollRewards(new Random());
        if (inst.hasCoinReward()) {
            board.markDirty();
        }
        return inst.coinReward;
    }

    private static Optional<Item> resolveCoin(Identifier id) {
        return Registries.ITEM.getOrEmpty(id)
                .filter(item -> item != Items.AIR);
    }

    private static void giveOrDrop(ServerPlayerEntity player, ItemStack stack) {
        if (stack == null || stack.isEmpty()) return;
        if (!player.getInventory().insertStack(stack)) {
            player.dropItem(stack, false);
        }
    }

    public static BoardViewData buildBoardView(ServerPlayerEntity player, NoticeBoardBlockEntity board,
                                               int initialSlot, String feedback, boolean feedbackError) {
        board.checkResetIfNeeded();
        MinecraftServer server = player.getServer();
        PlayerQuestState state = PlayerQuestState.get(server);
        long now = System.currentTimeMillis();
        if (server != null) {
            state.pruneAllExpired(server, now);
        }
        BoardViewData dto = new BoardViewData();
        dto.boardPos = board.getPos();
        dto.nextResetEpochMs = board.getNextResetEpochMs();
        dto.serverNowEpochMs = now;
        dto.initialSlot = initialSlot;
        dto.feedbackMessage = feedback == null ? "" : feedback;
        dto.feedbackError = feedbackError;

        if (server != null) {
            PartyState partyState = PartyState.get(server);
            PartyState.Party party = partyState.getPartyOf(player.getUuid());
            if (party != null) {
                int onlineCount = 0;
                for (UUID mid : party.members) {
                    if (server.getPlayerManager().getPlayer(mid) != null) {
                        onlineCount++;
                    }
                }
                dto.partyOnlineCount = onlineCount;
                dto.partyTotalCount = party.members.size();
                dto.isPartyLeader = party.leaderId.equals(player.getUuid());
            }
        }

        List<QuestInstance> quests = board.getQuests();
        for (int i = 0; i < quests.size(); i++) {
            QuestInstance inst = quests.get(i);
            QuestDefinition def = QuestRegistry.getById(inst.questId);
            if (def == null) continue;

            BoardViewData.SlotView sv = new BoardViewData.SlotView();
            sv.slotIndex = i;
            sv.instanceId = inst.instanceId;
            sv.questId = inst.questId;
            sv.category = inst.category;
            sv.rank = inst.rank;
            sv.title = def.title;
            sv.lore = def.lore;
            sv.objectiveText = def.objectiveText;
            sv.xpReward = def.xp;

            ensureCoinReward(board, inst);
            sv.platinumReward = inst.platinumReward;
            sv.goldReward = inst.goldReward;
            sv.silverReward = inst.silverReward;
            sv.coinReward = inst.coinReward;
            if (sv.platinumReward > 0) {
                resolveCoin(PLATINUM_COIN_ID).ifPresent(coin -> sv.rewardStacks.add(new ItemStack(coin, sv.platinumReward)));
            }
            if (sv.goldReward > 0) {
                resolveCoin(GOLD_COIN_ID).ifPresent(coin -> sv.rewardStacks.add(new ItemStack(coin, sv.goldReward)));
            }
            if (sv.silverReward > 0) {
                resolveCoin(SILVER_COIN_ID).ifPresent(coin -> sv.rewardStacks.add(new ItemStack(coin, sv.silverReward)));
            }
            if (sv.coinReward > 0) {
                resolveCoin(COPPER_COIN_ID).ifPresent(coin -> sv.rewardStacks.add(new ItemStack(coin, sv.coinReward)));
            }

            PlayerQuestEntry entry = state.getActiveEntry(player.getUuid(), inst.instanceId);
            boolean completed = state.isCompleted(player.getUuid(), inst.instanceId);

            if (completed) {
                sv.status = BoardViewData.Status.COMPLETED;
            } else if (entry == null) {
                sv.status = BoardViewData.Status.AVAILABLE;
            } else if (isReadyToTurnIn(player, entry, def)) {
                sv.status = BoardViewData.Status.READY;
            } else {
                sv.status = BoardViewData.Status.ACTIVE;
            }

            fillProgressLines(sv, player, entry, def);
            fillRiddleView(sv, inst, entry, def);
            dto.slots.add(sv);
        }
        return dto;
    }

    private static void fillProgressLines(BoardViewData.SlotView sv, ServerPlayerEntity player,
                                          PlayerQuestEntry entry, QuestDefinition def) {
        QuestCategory cat = def.getCategoryEnum();
        if (cat == QuestCategory.SLAY && def.slayTargets != null) {
            for (int i = 0; i < def.slayTargets.size(); i++) {
                QuestDefinition.SlayTarget t = def.slayTargets.get(i);
                int cur = (entry != null && i < entry.slayProgress.size()) ? entry.slayProgress.get(i) : 0;
                if (sv.status == BoardViewData.Status.COMPLETED) cur = t.count;
                sv.progressLines.add(new BoardViewData.ProgressLine(t.label, Math.min(cur, t.count), t.count, false));
            }
        } else if ((cat == QuestCategory.GATHER || cat == QuestCategory.RELIC) && def.gatherTargets != null) {
            for (QuestDefinition.ItemRequirement req : def.gatherTargets) {
                int has = countPlayerItem(player, req.resolveItem());
                if (sv.status == BoardViewData.Status.COMPLETED) has = req.count;
                sv.progressLines.add(new BoardViewData.ProgressLine(req.label, Math.min(has, req.count), req.count, false));
            }
        } else if (def.riddle != null && "ITEM_RIDDLE".equalsIgnoreCase(def.riddle.type) && def.riddle.requiredItems != null) {
            for (QuestDefinition.ItemRequirement req : def.riddle.requiredItems) {
                int has = countPlayerItem(player, req.resolveItem());
                if (sv.status == BoardViewData.Status.COMPLETED) has = req.count;
                sv.progressLines.add(new BoardViewData.ProgressLine(req.label, Math.min(has, req.count), req.count, true));
            }
        } else if (def.riddle != null && "BIOME_CHECK".equalsIgnoreCase(def.riddle.type)) {
            int done = (sv.status == BoardViewData.Status.COMPLETED || (entry != null && entry.biomeReached)) ? 1 : 0;
            sv.progressLines.add(new BoardViewData.ProgressLine("Khám phá vùng manh mối", done, 1, false));
        } else if (def.riddle != null && "MULTI_QUIZ".equalsIgnoreCase(def.riddle.type)) {
            int total = def.riddle.questions != null ? def.riddle.questions.size() : 3;
            int done = (sv.status == BoardViewData.Status.COMPLETED || (entry != null && entry.riddleSolved)) ? total : (entry != null ? entry.quizStep : 0);
            sv.progressLines.add(new BoardViewData.ProgressLine("Chuỗi câu hỏi", done, total, false));
        } else if (def.riddle != null) {
            int done = (sv.status == BoardViewData.Status.COMPLETED || (entry != null && entry.riddleSolved)) ? 1 : 0;
            sv.progressLines.add(new BoardViewData.ProgressLine("Giải mã câu đố", done, 1, false));
        }
    }

    private static void fillRiddleView(BoardViewData.SlotView sv, QuestInstance inst,
                                       PlayerQuestEntry entry, QuestDefinition def) {
        if (def.riddle == null) return;
        QuestDefinition.RiddleData r = def.riddle;
        sv.riddleType = r.type.toUpperCase();
        sv.riddleSolved = entry != null && entry.riddleSolved;
        sv.biomeReached = entry != null && entry.biomeReached;
        sv.attemptsUsed = entry != null ? entry.attemptsUsed : 0;
        sv.biomeHint = r.biomeHint == null ? "" : r.biomeHint;

        if ("DYNAMIC_CAESAR".equalsIgnoreCase(r.type)) {
            String cipher = inst.dynamicCipherWord.isEmpty() ? "KVTQ" : inst.dynamicCipherWord;
            int shift = inst.dynamicShift > 0 ? inst.dynamicShift : 2;
            sv.riddlePrompt = String.format(r.prompt, cipher, shift);
            sv.maxAttempts = r.maxAttempts;
        } else if ("MULTI_QUIZ".equalsIgnoreCase(r.type)) {
            sv.quizTotal = r.questions != null ? r.questions.size() : 0;
            sv.quizStep = entry != null ? entry.quizStep : 0;
            sv.maxAttempts = r.maxMistakes + 1;
            if (r.questions != null && sv.quizStep < r.questions.size() && !sv.riddleSolved) {
                QuestDefinition.QuizQuestion q = r.questions.get(sv.quizStep);
                sv.riddlePrompt = q.prompt;
                sv.riddleChoices.addAll(q.choices);
            } else {
                sv.riddlePrompt = "Bạn đã vượt qua toàn bộ thử thách của Hội Học Giả!";
            }
        } else if ("MULTIPLE_CHOICE".equalsIgnoreCase(r.type)) {
            sv.riddlePrompt = r.prompt;
            sv.riddleChoices.addAll(r.choices);
            sv.maxAttempts = r.maxAttempts;
        } else {
            sv.riddlePrompt = r.prompt;
            sv.maxAttempts = r.maxAttempts;
        }
    }

    public static boolean isReadyToTurnIn(ServerPlayerEntity player, PlayerQuestEntry entry, QuestDefinition def) {
        if (entry == null || def == null) return false;
        QuestCategory cat = def.getCategoryEnum();
        if (cat == QuestCategory.SLAY) {
            if (def.slayTargets == null || def.slayTargets.isEmpty()) return false;
            for (int i = 0; i < def.slayTargets.size(); i++) {
                int cur = i < entry.slayProgress.size() ? entry.slayProgress.get(i) : 0;
                if (cur < def.slayTargets.get(i).count) return false;
            }
            return true;
        }
        if (cat == QuestCategory.GATHER || cat == QuestCategory.RELIC) {
            if (def.gatherTargets == null || def.gatherTargets.isEmpty()) return false;
            for (QuestDefinition.ItemRequirement req : def.gatherTargets) {
                if (countPlayerItem(player, req.resolveItem()) < req.count) return false;
            }
            return true;
        }
        if (cat == QuestCategory.RIDDLE && def.riddle != null) {
            String t = def.riddle.type.toUpperCase();
            if ("ITEM_RIDDLE".equals(t)) {
                if (def.riddle.requiredItems == null) return false;
                for (QuestDefinition.ItemRequirement req : def.riddle.requiredItems) {
                    if (countPlayerItem(player, req.resolveItem()) < req.count) return false;
                }
                return true;
            }
            if ("BIOME_CHECK".equals(t)) {
                return entry.biomeReached || entry.riddleSolved;
            }
            return entry.riddleSolved;
        }
        return false;
    }

    public static int countPlayerItem(ServerPlayerEntity player, Item item) {
        if (item == Items.AIR) return 0;
        int total = 0;
        for (int i = 0; i < player.getInventory().size(); i++) {
            ItemStack st = player.getInventory().getStack(i);
            if (!st.isEmpty() && st.isOf(item)) {
                total += st.getCount();
            }
        }
        return total;
    }

    private static boolean consumePlayerItem(ServerPlayerEntity player, Item item, int amount) {
        if (countPlayerItem(player, item) < amount) return false;
        int left = amount;
        for (int i = 0; i < player.getInventory().size() && left > 0; i++) {
            ItemStack st = player.getInventory().getStack(i);
            if (!st.isEmpty() && st.isOf(item)) {
                int take = Math.min(left, st.getCount());
                st.decrement(take);
                left -= take;
            }
        }
        return true;
    }

    public static String acceptQuest(ServerPlayerEntity player, NoticeBoardBlockEntity board, int slot) {
        board.checkResetIfNeeded();
        List<QuestInstance> quests = board.getQuests();
        if (slot < 0 || slot >= quests.size()) return "Không tìm thấy tờ nhiệm vụ này!";
        QuestInstance inst = quests.get(slot);
        QuestDefinition def = QuestRegistry.getById(inst.questId);
        if (def == null) return "Dữ liệu nhiệm vụ không hợp lệ!";
        MinecraftServer server = player.getServer();
        PlayerQuestState state = PlayerQuestState.get(server);
        long now = System.currentTimeMillis();
        if (server != null) {
            state.pruneAllExpired(server, now);
        }
        long expiresAt = board.getNextResetEpochMs();
        if (expiresAt <= now) {
            return "Bảng nhiệm vụ đang làm mới, vui lòng thử lại!";
        }
        String boardDimId = board.getWorld() != null ? board.getWorld().getRegistryKey().getValue().toString() : "";

        if (state.isCompleted(player.getUuid(), inst.instanceId)) {
            return "Bạn đã hoàn thành nhiệm vụ này trong đợt rồi.";
        }
        if (state.getActiveEntry(player.getUuid(), inst.instanceId) != null) {
            return "Bạn đang nhận nhiệm vụ này rồi.";
        }

        boolean isSRank = inst.rank == QuestRank.S;
        PartyState.Party party = server != null ? PartyState.get(server).getPartyOf(player.getUuid()) : null;
        if (isSRank) {
            if (party == null) {
                return "Nhiệm vụ hạng S bắt buộc phải tạo hoặc tham gia Party!";
            }
            if (!party.leaderId.equals(player.getUuid())) {
                return "Chỉ Đội trưởng Party mới có thể nhận nhiệm vụ hạng S!";
            }
        }

        state.accept(player.getUuid(), inst, def, boardDimId, board.getPos(), expiresAt);
        player.getWorld().playSound(null, player.getBlockPos(), SoundEvents.UI_CARTOGRAPHY_TABLE_TAKE_RESULT, SoundCategory.PLAYERS, 1.0f, 1.0f);

        int syncedOnline = 0;
        int syncedOffline = 0;
        if (server != null && party != null) {
            String actorName = player.getGameProfile().getName();
            for (UUID mid : party.members) {
                if (mid.equals(player.getUuid())) continue;
                ServerPlayerEntity mate = server.getPlayerManager().getPlayer(mid);
                if (!isSRank && mate == null) continue;
                if (state.isCompleted(mid, inst.instanceId)) continue;
                if (state.getActiveEntry(mid, inst.instanceId) != null) continue;

                state.accept(mid, inst, def, boardDimId, board.getPos(), expiresAt);
                if (mate != null) {
                    syncedOnline++;
                    mate.getWorld().playSound(null, mate.getBlockPos(), SoundEvents.UI_CARTOGRAPHY_TABLE_TAKE_RESULT, SoundCategory.PLAYERS, 0.8f, 1.05f);
                    mate.sendMessage(Text.literal("[Party] ").formatted(Formatting.AQUA)
                            .append(Text.literal(actorName + " đã nhận nhiệm vụ chung: " + def.title).formatted(Formatting.YELLOW)), false);
                } else {
                    syncedOffline++;
                }
            }
        }

        String suffix = "";
        if (syncedOnline > 0 && syncedOffline > 0) {
            suffix = " (đồng bộ " + syncedOnline + " online, " + syncedOffline + " offline)";
        } else if (syncedOnline > 0) {
            suffix = " (đồng bộ cho " + syncedOnline + " đồng đội online)";
        } else if (syncedOffline > 0) {
            suffix = " (đồng bộ cho " + syncedOffline + " đồng đội offline)";
        }
        player.sendMessage(Text.literal("[Bảng Nhiệm Vụ] ").formatted(Formatting.GOLD)
                .append(Text.literal("Đã nhận: " + def.title + suffix).formatted(Formatting.YELLOW)), false);
        return null;
    }

    public static String abandonQuest(ServerPlayerEntity player, NoticeBoardBlockEntity board, int slot) {
        board.checkResetIfNeeded();
        MinecraftServer server = player.getServer();
        PlayerQuestState state = PlayerQuestState.get(server);
        if (server != null) {
            state.pruneAllExpired(server, System.currentTimeMillis());
        }
        List<QuestInstance> quests = board.getQuests();
        if (slot < 0 || slot >= quests.size()) return "Không tìm thấy nhiệm vụ!";
        QuestInstance inst = quests.get(slot);
        if (state.getActiveEntry(player.getUuid(), inst.instanceId) == null) {
            return "Bạn chưa nhận nhiệm vụ này (hoặc nhiệm vụ cũ đã hết hạn).";
        }
        state.abandon(player.getUuid(), inst.instanceId);
        player.getWorld().playSound(null, player.getBlockPos(), SoundEvents.ITEM_BOOK_PAGE_TURN, SoundCategory.PLAYERS, 1.0f, 0.75f);
        return null;
    }

    public static String turnInQuest(ServerPlayerEntity player, NoticeBoardBlockEntity board, int slot) {
        board.checkResetIfNeeded();
        MinecraftServer server = player.getServer();
        long now = System.currentTimeMillis();
        PlayerQuestState state = PlayerQuestState.get(server);
        if (server != null) {
            state.pruneAllExpired(server, now);
        }
        List<QuestInstance> quests = board.getQuests();
        if (slot < 0 || slot >= quests.size()) return "Không tìm thấy nhiệm vụ!";
        QuestInstance inst = quests.get(slot);
        QuestDefinition def = QuestRegistry.getById(inst.questId);
        if (def == null) return "Dữ liệu nhiệm vụ không hợp lệ!";
        PlayerQuestEntry entry = state.getActiveEntry(player.getUuid(), inst.instanceId);
        if (entry == null) return "Hãy nhận nhiệm vụ trước khi trả (hoặc nhiệm vụ cũ đã hết hạn sau lần làm mới bảng)!";
        if (entry.isExpired(now)) {
            state.abandon(player.getUuid(), inst.instanceId);
            return "Nhiệm vụ đã hết hạn sau lần làm mới bảng và đã bị hủy!";
        }
        if (!isReadyToTurnIn(player, entry, def)) {
            return "Bạn chưa hoàn thành đủ mục tiêu hoặc chưa đủ vật phẩm trong túi!";
        }

        ensureCoinReward(board, inst);

        boolean isSRank = inst.rank == QuestRank.S;
        PartyState.Party party = server != null ? PartyState.get(server).getPartyOf(player.getUuid()) : null;
        if (isSRank && party == null) {
            return "Nhiệm vụ hạng S chỉ có thể trả khi đang ở trong Party!";
        }

        // Danh sách nhận thưởng: bản thân + thành viên Party đang online chưa hoàn thành đợt này
        List<ServerPlayerEntity> recipients = new ArrayList<>();
        recipients.add(player);
        int offlineSkipped = 0;
        if (party != null) {
            for (UUID mid : party.members) {
                if (mid.equals(player.getUuid())) continue;
                ServerPlayerEntity mate = server.getPlayerManager().getPlayer(mid);
                if (mate == null) {
                    if (isSRank && !state.isCompleted(mid, inst.instanceId)) {
                        offlineSkipped++;
                    }
                    continue;
                }
                if (state.isCompleted(mid, inst.instanceId)) continue;
                recipients.add(mate);
            }
        }

        String turnInName = player.getGameProfile().getName();

        // Hạng S: không chia nhỏ — mỗi thành viên online nhận đủ 1–2 đồng bạch kim + full XP
        if (isSRank) {
            Optional<Item> platOpt = resolveCoin(PLATINUM_COIN_ID);
            if (inst.platinumReward > 0 && platOpt.isEmpty()) {
                return "Không tìm thấy item xu bạch kim (smp_currency:platinum_coin)!";
            }

            int pCount = inst.platinumReward;
            int xp = Math.max(0, def.xp);
            for (ServerPlayerEntity r : recipients) {
                if (pCount > 0) giveOrDrop(r, new ItemStack(platOpt.get(), pCount));
                if (xp > 0) r.addExperience(xp);

                state.markCompleted(r.getUuid(), inst.instanceId);
                r.getWorld().playSound(null, r.getBlockPos(), SoundEvents.ENTITY_PLAYER_LEVELUP, SoundCategory.PLAYERS, 1.0f, 1.0f);
                r.getWorld().playSound(null, r.getBlockPos(), SoundEvents.BLOCK_BELL_USE, SoundCategory.BLOCKS, 0.7f, 1.25f);

                StringBuilder rewardSummary = new StringBuilder();
                if (pCount > 0) rewardSummary.append("+").append(pCount).append(" Xu Bạch Kim");
                if (xp > 0) {
                    if (rewardSummary.length() > 0) rewardSummary.append(", ");
                    rewardSummary.append("+").append(xp).append(" XP");
                }
                String offNote = (r.getUuid().equals(player.getUuid()) && offlineSkipped > 0)
                        ? " [" + offlineSkipped + " thành viên offline không nhận thưởng]"
                        : "";
                String prefix = r.getUuid().equals(player.getUuid())
                        ? "[Hạng S Hoàn Thành] "
                        : "[Party Hạng S - " + turnInName + " trả] ";
                r.sendMessage(Text.literal(prefix).formatted(Formatting.LIGHT_PURPLE)
                        .append(Text.literal(def.title + " (" + rewardSummary + ")" + offNote).formatted(Formatting.GOLD)), false);
            }

            // Đánh dấu hoàn thành cho thành viên offline để không nhận thưởng lại lẻ sau này (phương án B)
            if (party != null) {
                for (UUID mid : party.members) {
                    if (server.getPlayerManager().getPlayer(mid) == null && !state.isCompleted(mid, inst.instanceId)) {
                        state.markCompleted(mid, inst.instanceId);
                    }
                }
            }
            return null;
        }

        // Hạng D, C, B, A: giữ nguyên logic chia đều xu đồng + XP
        UUID remainderOwnerId = player.getUuid();
        if (party != null) {
            for (ServerPlayerEntity r : recipients) {
                if (r.getUuid().equals(party.leaderId)) {
                    remainderOwnerId = party.leaderId;
                    break;
                }
            }
        }

        int n = recipients.size();
        int totalCopper = BoardViewData.toTotalCopper(inst.goldReward, inst.silverReward, inst.coinReward);
        int baseCopper = totalCopper / n;
        int remCopper = totalCopper % n;
        int baseXp = Math.max(0, def.xp) / n;
        int remXp = Math.max(0, def.xp) % n;

        int[] golds = new int[n];
        int[] silvers = new int[n];
        int[] coppers = new int[n];
        int[] xps = new int[n];
        boolean needGold = false;
        boolean needSilver = false;
        boolean needCopper = false;

        for (int i = 0; i < n; i++) {
            boolean getsRemainder = recipients.get(i).getUuid().equals(remainderOwnerId);
            if (n == 1) {
                golds[i] = inst.goldReward;
                silvers[i] = inst.silverReward;
                coppers[i] = inst.coinReward;
                xps[i] = Math.max(0, def.xp);
            } else {
                int shareCopper = baseCopper + (getsRemainder ? remCopper : 0);
                golds[i] = shareCopper / 100;
                silvers[i] = (shareCopper % 100) / 10;
                coppers[i] = shareCopper % 10;
                xps[i] = baseXp + (getsRemainder ? remXp : 0);
            }
            if (golds[i] > 0) needGold = true;
            if (silvers[i] > 0) needSilver = true;
            if (coppers[i] > 0) needCopper = true;
        }

        Optional<Item> goldOpt = resolveCoin(GOLD_COIN_ID);
        Optional<Item> silverOpt = resolveCoin(SILVER_COIN_ID);
        Optional<Item> copperOpt = resolveCoin(COPPER_COIN_ID);
        if (needGold && goldOpt.isEmpty()) {
            return "Không tìm thấy item xu vàng (smp_currency:gold_coin)!";
        }
        if (needSilver && silverOpt.isEmpty()) {
            return "Không tìm thấy item xu bạc (smp_currency:silver_coin)!";
        }
        if (needCopper && copperOpt.isEmpty()) {
            return "Chưa cài mod smp_currency nên không thể trả thưởng xu đồng!";
        }

        QuestCategory cat = def.getCategoryEnum();
        boolean shouldConsumeTarget = (cat == QuestCategory.GATHER)
                || (cat == QuestCategory.RELIC && CONSUME_RELIC_ON_TURN_IN);
        if (shouldConsumeTarget && def.gatherTargets != null) {
            for (QuestDefinition.ItemRequirement req : def.gatherTargets) {
                if (!consumePlayerItem(player, req.resolveItem(), req.count)) {
                    return "Thiếu vật phẩm: " + req.label;
                }
            }
        } else if (def.riddle != null && "ITEM_RIDDLE".equalsIgnoreCase(def.riddle.type) && def.riddle.requiredItems != null) {
            for (QuestDefinition.ItemRequirement req : def.riddle.requiredItems) {
                if (!consumePlayerItem(player, req.resolveItem(), req.count)) {
                    return "Bạn chưa mang đủ vật phẩm bí ẩn theo gợi ý!";
                }
            }
        }

        boolean isPartyPayout = n > 1;
        for (int i = 0; i < n; i++) {
            ServerPlayerEntity r = recipients.get(i);
            int g = golds[i];
            int s = silvers[i];
            int c = coppers[i];
            int xp = xps[i];

            if (g > 0) giveOrDrop(r, new ItemStack(goldOpt.get(), g));
            if (s > 0) giveOrDrop(r, new ItemStack(silverOpt.get(), s));
            if (c > 0) giveOrDrop(r, new ItemStack(copperOpt.get(), c));
            if (xp > 0) r.addExperience(xp);

            state.markCompleted(r.getUuid(), inst.instanceId);
            r.getWorld().playSound(null, r.getBlockPos(), SoundEvents.ENTITY_PLAYER_LEVELUP, SoundCategory.PLAYERS, 0.9f, 1.05f);
            r.getWorld().playSound(null, r.getBlockPos(), SoundEvents.BLOCK_BELL_USE, SoundCategory.BLOCKS, 0.6f, 1.2f);

            StringBuilder rewardSummary = new StringBuilder();
            if (g > 0) rewardSummary.append("+").append(g).append(" Xu Vàng");
            if (s > 0) {
                if (rewardSummary.length() > 0) rewardSummary.append(", ");
                rewardSummary.append("+").append(s).append(" Xu Bạc");
            }
            if (c > 0) {
                if (rewardSummary.length() > 0) rewardSummary.append(", ");
                rewardSummary.append("+").append(c).append(" Xu Đồng");
            }
            if (xp > 0) {
                if (rewardSummary.length() > 0) rewardSummary.append(", ");
                rewardSummary.append("+").append(xp).append(" XP");
            }
            String rewardSuffix = rewardSummary.length() > 0 ? " (" + rewardSummary + ")" : "";
            if (isPartyPayout) {
                boolean hasRem = r.getUuid().equals(remainderOwnerId) && (remCopper > 0 || remXp > 0);
                String remNote = hasRem ? " [gồm phần dư]" : "";
                String prefix = r.getUuid().equals(player.getUuid())
                        ? "[Party Hoàn Thành] "
                        : "[Party - " + turnInName + " trả] ";
                r.sendMessage(Text.literal(prefix).formatted(Formatting.AQUA)
                        .append(Text.literal("[" + def.getRankEnum().getCode() + "] " + def.title + rewardSuffix + remNote).formatted(Formatting.GOLD)), false);
            } else {
                r.sendMessage(Text.literal("[Hoàn Thành] ").formatted(Formatting.GREEN)
                        .append(Text.literal("[" + def.getRankEnum().getCode() + "] " + def.title + rewardSuffix).formatted(Formatting.GOLD)), false);
            }
        }
        return null;
    }

    public static String submitRiddle(ServerPlayerEntity player, NoticeBoardBlockEntity board, int slot, String rawAnswer) {
        board.checkResetIfNeeded();
        MinecraftServer server = player.getServer();
        long now = System.currentTimeMillis();
        PlayerQuestState state = PlayerQuestState.get(server);
        if (server != null) {
            state.pruneAllExpired(server, now);
        }
        List<QuestInstance> quests = board.getQuests();
        if (slot < 0 || slot >= quests.size()) return "ERR:Không tìm thấy nhiệm vụ!";
        QuestInstance inst = quests.get(slot);
        QuestDefinition def = QuestRegistry.getById(inst.questId);
        if (def == null || def.riddle == null) return "ERR:Nhiệm vụ này không phải giải đố!";
        PlayerQuestEntry entry = state.getActiveEntry(player.getUuid(), inst.instanceId);
        if (entry == null) return "ERR:Hãy nhấn 'Nhận Nhiệm Vụ' trước khi giải đố (hoặc nhiệm vụ cũ đã hết hạn)!";
        if (entry.isExpired(now)) {
            state.abandon(player.getUuid(), inst.instanceId);
            return "ERR:Nhiệm vụ đã hết hạn sau lần làm mới bảng và đã bị hủy!";
        }
        if (entry.riddleSolved) return "OK:Câu đố đã được giải xong! Hãy nhấn Trả Nhiệm Vụ.";

        QuestDefinition.RiddleData r = def.riddle;
        String type = r.type.toUpperCase();
        String answer = rawAnswer == null ? "" : rawAnswer.trim();

        if ("MULTIPLE_CHOICE".equals(type)) {
            int chosen;
            try {
                chosen = Integer.parseInt(answer);
            } catch (NumberFormatException e) {
                return "ERR:Lựa chọn không hợp lệ.";
            }
            if (chosen == r.answerIndex) {
                entry.riddleSolved = true;
                state.markDirty();
                playSuccessSound(player);
                return "OK:Chính xác! Hãy nhấn 'Trả Nhiệm Vụ' để nhận thưởng.";
            } else {
                entry.attemptsUsed++;
                if (r.maxAttempts > 0 && entry.attemptsUsed >= r.maxAttempts) {
                    state.abandon(player.getUuid(), inst.instanceId);
                    playFailSound(player);
                    return "ERR:Sai quá số lần! Bạn có thể nhận lại nhiệm vụ để thử lại.";
                }
                state.markDirty();
                playFailSound(player);
                return "ERR:Chưa đúng! Còn " + (r.maxAttempts - entry.attemptsUsed) + " lượt thử.";
            }
        }

        if ("PASSCODE".equals(type) || "DYNAMIC_CAESAR".equals(type)) {
            String expected = "DYNAMIC_CAESAR".equals(type) ? inst.dynamicPlainWord : r.answer;
            if (answer.equalsIgnoreCase(expected.trim())) {
                entry.riddleSolved = true;
                state.markDirty();
                playSuccessSound(player);
                return "OK:Mật mã chính xác! Nhấn 'Trả Nhiệm Vụ' để lĩnh thưởng.";
            } else {
                entry.attemptsUsed++;
                if (r.maxAttempts > 0 && entry.attemptsUsed >= r.maxAttempts) {
                    state.abandon(player.getUuid(), inst.instanceId);
                    playFailSound(player);
                    return "ERR:Sai mật mã quá số lần! Bạn có thể nhận lại nhiệm vụ để thử lần nữa.";
                }
                state.markDirty();
                playFailSound(player);
                return "ERR:Sai mật mã! Còn " + (r.maxAttempts - entry.attemptsUsed) + " lượt thử.";
            }
        }

        if ("MULTI_QUIZ".equals(type)) {
            if (r.questions == null || entry.quizStep >= r.questions.size()) {
                entry.riddleSolved = true;
                state.markDirty();
                return "OK:Đã hoàn thành chuỗi câu hỏi!";
            }
            int chosen;
            try {
                chosen = Integer.parseInt(answer);
            } catch (NumberFormatException e) {
                return "ERR:Lựa chọn không hợp lệ.";
            }
            QuestDefinition.QuizQuestion q = r.questions.get(entry.quizStep);
            if (chosen == q.answerIndex) {
                entry.quizStep++;
                if (entry.quizStep >= r.questions.size()) {
                    entry.riddleSolved = true;
                    state.markDirty();
                    playSuccessSound(player);
                    return "OK:Xuất sắc! Đã trả lời đúng cả " + r.questions.size() + " câu. Hãy nhận thưởng!";
                }
                state.markDirty();
                playSuccessSound(player);
                return "OK:Đúng rồi! Mời tiếp tục câu " + (entry.quizStep + 1) + "/" + r.questions.size() + ".";
            } else {
                entry.attemptsUsed++;
                int maxTries = r.maxMistakes + 1;
                if (entry.attemptsUsed >= maxTries) {
                    entry.quizStep = 0;
                    entry.attemptsUsed = 0;
                    state.markDirty();
                    playFailSound(player);
                    return "ERR:Đã sai quá " + r.maxMistakes + " lần! Chuỗi câu hỏi đặt lại từ câu 1.";
                }
                state.markDirty();
                playFailSound(player);
                return "ERR:Chưa đúng! Cẩn thận — chỉ còn " + (maxTries - entry.attemptsUsed) + " cơ hội sai.";
            }
        }

        if ("BIOME_CHECK".equals(type)) {
            if (checkPlayerBiome(player, def)) {
                entry.biomeReached = true;
                entry.riddleSolved = true;
                state.markDirty();
                playSuccessSound(player);
                return "OK:Bạn đang ở đúng vùng manh mối! Nhấn 'Trả Nhiệm Vụ'.";
            }
            playFailSound(player);
            return "ERR:Bạn chưa đến vùng đất trong manh mối (" + (r.biomeHint == null ? "" : r.biomeHint) + ").";
        }

        return "ERR:Hãy mang đúng vật phẩm gợi ý rồi nhấn 'Trả Nhiệm Vụ'.";
    }

    public static void onEntityKilled(ServerWorld world, ServerPlayerEntity player, LivingEntity killed) {
        String entityId = EntityType.getId(killed.getType()).toString();
        String dimId = world.getRegistryKey().getValue().toString();
        MinecraftServer server = world.getServer();
        PlayerQuestState state = PlayerQuestState.get(server);
        long now = System.currentTimeMillis();
        state.pruneAllExpired(server, now);
        boolean isBoss = BossProtectionHandler.isProtectedBoss(killed);
        boolean changed = false;

        Set<UUID> targetIds = new LinkedHashSet<>();
        targetIds.add(player.getUuid());
        PartyState.Party party = PartyState.get(server).getPartyOf(player.getUuid());
        if (party != null) {
            for (UUID mid : party.members) {
                if (mid.equals(player.getUuid())) continue;
                boolean online = server.getPlayerManager().getPlayer(mid) != null;
                if (isBoss || (online && QuestConfig.get().sharePartySlayProgress)) {
                    targetIds.add(mid);
                }
            }
        }

        for (UUID tid : targetIds) {
            ServerPlayerEntity targetOnline = server.getPlayerManager().getPlayer(tid);
            for (PlayerQuestEntry entry : state.getActive(tid).values()) {
                if (entry.isExpired(now)) continue;
                if (entry.category != QuestCategory.SLAY) continue;
                // Với thành viên offline, chỉ cộng tiến độ cho nhiệm vụ hạng S
                if (targetOnline == null && entry.rank != QuestRank.S) continue;

                QuestDefinition def = QuestRegistry.getById(entry.questId);
                if (def == null || def.slayTargets == null) continue;

                for (int i = 0; i < def.slayTargets.size(); i++) {
                    QuestDefinition.SlayTarget t = def.slayTargets.get(i);
                    while (entry.slayProgress.size() <= i) entry.slayProgress.add(0);
                    int cur = entry.slayProgress.get(i);
                    if (cur >= t.count) continue;
                    if (t.dimension != null && !t.dimension.isEmpty() && !t.dimension.equals(dimId)) continue;
                    if (t.entities != null && t.entities.contains(entityId)) {
                        cur++;
                        entry.slayProgress.set(i, cur);
                        changed = true;
                        if (targetOnline != null) {
                            targetOnline.sendMessage(Text.literal("[" + def.title + "] ").formatted(Formatting.GOLD)
                                    .append(Text.literal(t.label + ": " + cur + "/" + t.count).formatted(cur >= t.count ? Formatting.GREEN : Formatting.WHITE)), true);
                            if (isReadyToTurnIn(targetOnline, entry, def)) {
                                targetOnline.sendMessage(Text.literal("[" + def.title + "] Đã đủ mục tiêu! Quay lại Bảng Nhiệm Vụ để trả thưởng.").formatted(Formatting.GREEN), false);
                                playSuccessSound(targetOnline);
                            }
                        }
                    }
                }
            }
        }
        if (changed) state.markDirty();
    }

    public static void checkAllPlayersBiomes(MinecraftServer server) {
        PlayerQuestState state = PlayerQuestState.get(server);
        long now = System.currentTimeMillis();
        state.pruneAllExpired(server, now);
        boolean changed = false;
        for (ServerPlayerEntity player : server.getPlayerManager().getPlayerList()) {
            for (PlayerQuestEntry entry : state.getActive(player.getUuid()).values()) {
                if (entry.isExpired(now)) continue;
                if (entry.biomeReached || entry.category != QuestCategory.RIDDLE) continue;
                QuestDefinition def = QuestRegistry.getById(entry.questId);
                if (def == null || def.riddle == null || !"BIOME_CHECK".equalsIgnoreCase(def.riddle.type)) continue;
                if (checkPlayerBiome(player, def)) {
                    entry.biomeReached = true;
                    entry.riddleSolved = true;
                    changed = true;
                    playSuccessSound(player);
                    player.sendMessage(Text.literal("[Bảng Nhiệm Vụ] Đã tìm thấy manh mối của \"" + def.title + "\"! Quay lại bảng để nhận thưởng.").formatted(Formatting.GREEN), false);
                }
            }
        }
        if (changed) state.markDirty();
    }

    public static boolean checkPlayerBiome(ServerPlayerEntity player, QuestDefinition def) {
        if (def == null || def.riddle == null || def.riddle.targetBiomes == null) return false;
        Optional<RegistryKey<Biome>> keyOpt = player.getWorld().getBiome(player.getBlockPos()).getKey();
        if (keyOpt.isEmpty()) return false;
        String currentBiome = keyOpt.get().getValue().toString();
        return def.riddle.targetBiomes.contains(currentBiome);
    }

    private static void playSuccessSound(ServerPlayerEntity player) {
        player.getWorld().playSound(null, player.getBlockPos(), SoundEvents.ENTITY_VILLAGER_YES, SoundCategory.PLAYERS, 0.9f, 1.15f);
    }

    private static void playFailSound(ServerPlayerEntity player) {
        player.getWorld().playSound(null, player.getBlockPos(), SoundEvents.BLOCK_CHAIN_BREAK, SoundCategory.PLAYERS, 0.9f, 0.85f);
    }
}
