package com.questboard;

import com.questboard.block.ModBlocks;
import com.questboard.client.BbModelLoader;
import com.questboard.client.NoticeBoardRenderer;
import com.questboard.client.PartyScreen;
import com.questboard.client.QuestBoardScreen;
import com.questboard.client.QuestDetailScreen;
import com.questboard.network.BoardViewData;
import com.questboard.network.PartyViewData;
import com.questboard.network.QuestNetworking;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.api.EnvType;
import net.fabricmc.api.Environment;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.client.rendering.v1.BlockEntityRendererRegistry;
import net.fabricmc.fabric.api.networking.v1.PacketByteBufs;
import net.fabricmc.fabric.api.resource.ResourceManagerHelper;
import net.fabricmc.fabric.api.resource.SimpleSynchronousResourceReloadListener;
import net.minecraft.client.option.KeyBinding;
import net.minecraft.client.util.InputUtil;
import net.minecraft.resource.ResourceManager;
import net.minecraft.resource.ResourceType;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.BlockPos;
import org.lwjgl.glfw.GLFW;

@Environment(EnvType.CLIENT)
public class NoticeBoardQuestsClient implements ClientModInitializer {
    private static KeyBinding openPartyKey;
    private static BlockPos pendingReturnPos = null;
    private static int pendingReturnSlot = -1;

    public static void openPartyFromHotkey() {
        pendingReturnPos = null;
        pendingReturnSlot = -1;
        ClientPlayNetworking.send(QuestNetworking.REQUEST_PARTY_C2S, PacketByteBufs.empty());
    }

    public static void openPartyFromBoard(BlockPos boardPos, int slot) {
        pendingReturnPos = boardPos;
        pendingReturnSlot = slot;
        ClientPlayNetworking.send(QuestNetworking.REQUEST_PARTY_C2S, PacketByteBufs.empty());
    }

    public static String getOpenPartyKeyLabel() {
        return openPartyKey == null ? "O" : openPartyKey.getBoundKeyLocalizedText().getString();
    }

    @Override
    public void onInitializeClient() {
        BlockEntityRendererRegistry.register(ModBlocks.NOTICE_BOARD_BE, NoticeBoardRenderer::new);

        openPartyKey = KeyBindingHelper.registerKeyBinding(new KeyBinding(
                "key.noticeboardquests.open_party",
                InputUtil.Type.KEYSYM,
                GLFW.GLFW_KEY_O,
                "key.category.noticeboardquests"
        ));

        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            while (openPartyKey.wasPressed()) {
                if (client.player != null && client.currentScreen == null) {
                    openPartyFromHotkey();
                }
            }
        });

        ResourceManagerHelper.get(ResourceType.CLIENT_RESOURCES).registerReloadListener(new SimpleSynchronousResourceReloadListener() {
            @Override
            public Identifier getFabricId() {
                return new Identifier(NoticeBoardQuestsMod.MOD_ID, "bbmodel_reload");
            }

            @Override
            public void reload(ResourceManager manager) {
                BbModelLoader.invalidate();
            }
        });

        ClientPlayNetworking.registerGlobalReceiver(QuestNetworking.OPEN_BOARD_S2C, (client, handler, buf, responseSender) -> {
            BoardViewData data = BoardViewData.read(buf);
            client.execute(() -> {
                if (data.initialSlot >= 0 && data.initialSlot < data.slots.size()) {
                    client.setScreen(new QuestDetailScreen(data, data.initialSlot));
                } else {
                    client.setScreen(new QuestBoardScreen(data));
                }
            });
        });

        ClientPlayNetworking.registerGlobalReceiver(QuestNetworking.PARTY_VIEW_S2C, (client, handler, buf, responseSender) -> {
            PartyViewData data = PartyViewData.read(buf);
            client.execute(() -> {
                if (data.forceOpen) {
                    BlockPos retPos = pendingReturnPos;
                    int retSlot = pendingReturnSlot;
                    pendingReturnPos = null;
                    pendingReturnSlot = -1;
                    client.setScreen(new PartyScreen(data, retPos, retSlot));
                } else if (client.currentScreen instanceof PartyScreen existing) {
                    existing.updateData(data);
                }
            });
        });
    }
}
