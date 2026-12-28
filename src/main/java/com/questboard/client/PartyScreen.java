package com.questboard.client;

import com.questboard.NoticeBoardQuestsClient;
import com.questboard.network.PartyViewData;
import com.questboard.network.QuestNetworking;
import net.fabricmc.api.EnvType;
import net.fabricmc.api.Environment;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.networking.v1.PacketByteBufs;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.widget.TextFieldWidget;
import net.minecraft.client.sound.PositionedSoundInstance;
import net.minecraft.network.PacketByteBuf;
import net.minecraft.sound.SoundEvents;
import net.minecraft.text.Text;
import net.minecraft.util.math.BlockPos;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

@Environment(EnvType.CLIENT)
public class PartyScreen extends Screen {
    private static final int MEMBERS_PER_PAGE = 6;
    private static final int ONLINE_PER_PAGE = 5;
    private static final int INVITES_PER_PAGE = 3;
    private static final UUID NIL_UUID = new UUID(0L, 0L);

    private PartyViewData data;
    private final BlockPos returnBoardPos;
    private final int returnSlot;

    private TextFieldWidget searchField;
    private String lastSearch = "";
    private List<PartyViewData.OnlinePlayerView> filteredOnline = new ArrayList<>();

    private int memberPage = 0;
    private int onlinePage = 0;
    private int invitePage = 0;

    private long dataReceivedAtMs = System.currentTimeMillis();
    private long confirmDisbandUntilMs = 0L;

    private final List<ActionButton> buttons = new ArrayList<>();

    private int panelX, panelY, panelW, panelH;
    private int contentTop, contentH;
    private int leftX, leftW, rightX, rightW;

    private static class ActionButton {
        final int x, y, w, h;
        final String label;
        final boolean enabled;
        final int baseFill, hoverFill, borderColor;
        final Runnable onClick;

        ActionButton(int x, int y, int w, int h, String label, boolean enabled,
                     int baseFill, int hoverFill, int borderColor, Runnable onClick) {
            this.x = x;
            this.y = y;
            this.w = w;
            this.h = h;
            this.label = label;
            this.enabled = enabled;
            this.baseFill = baseFill;
            this.hoverFill = hoverFill;
            this.borderColor = borderColor;
            this.onClick = onClick;
        }
    }

    public PartyScreen(PartyViewData data, BlockPos returnBoardPos, int returnSlot) {
        super(Text.literal("Party"));
        this.data = data;
        this.returnBoardPos = returnBoardPos;
        this.returnSlot = returnSlot;
        this.dataReceivedAtMs = System.currentTimeMillis();
    }

    public void updateData(PartyViewData newData) {
        boolean layoutChanged = (this.data.inParty != newData.inParty)
                || (this.data.isLeader != newData.isLeader);
        this.data = newData;
        this.dataReceivedAtMs = System.currentTimeMillis();
        if (!newData.inParty) {
            this.confirmDisbandUntilMs = 0L;
        }
        if (layoutChanged && this.client != null && panelW > 0) {
            this.clearAndInit();
        } else {
            refreshFilteredOnline();
            clampPages();
            rebuildButtons();
        }
    }

    @Override
    protected void init() {
        panelW = Math.min(436, this.width - 14);
        panelH = Math.min(248, this.height - 12);
        panelX = (this.width - panelW) / 2;
        panelY = (this.height - panelH) / 2;

        contentTop = panelY + 32;
        int contentBottom = panelY + panelH - 38;
        contentH = contentBottom - contentTop;

        int innerX = panelX + 10;
        int innerW = panelW - 20;
        int gap = 8;

        if (data.inParty) {
            leftW = (int) ((innerW - gap) * 0.55);
        } else {
            leftW = (innerW - gap) / 2;
        }
        rightW = innerW - gap - leftW;
        leftX = innerX;
        rightX = leftX + leftW + gap;

        searchField = new TextFieldWidget(
                this.textRenderer,
                rightX + 8,
                contentTop + 22,
                rightW - 16,
                16,
                Text.literal("Tìm người chơi")
        );
        searchField.setMaxLength(32);
        searchField.setText(lastSearch);
        searchField.setEditableColor(0xFFF4E6C5);
        this.addDrawableChild(searchField);

        refreshFilteredOnline();
        clampPages();
        rebuildButtons();
    }

    private void refreshFilteredOnline() {
        filteredOnline.clear();
        String q = searchField != null ? searchField.getText().trim().toLowerCase(Locale.ROOT) : lastSearch.toLowerCase(Locale.ROOT);
        for (PartyViewData.OnlinePlayerView op : data.availablePlayers) {
            if (q.isEmpty() || op.name.toLowerCase(Locale.ROOT).contains(q)) {
                filteredOnline.add(op);
            }
        }
        boolean showSearch = data.inParty && data.isLeader;
        if (searchField != null) {
            searchField.setVisible(showSearch);
            searchField.setEditable(showSearch);
            if (!showSearch) {
                searchField.setFocused(false);
            }
        }
    }

    private void clampPages() {
        int maxMemberPage = Math.max(0, (data.members.size() - 1) / MEMBERS_PER_PAGE);
        memberPage = Math.max(0, Math.min(memberPage, maxMemberPage));

        int maxOnlinePage = Math.max(0, (filteredOnline.size() - 1) / ONLINE_PER_PAGE);
        onlinePage = Math.max(0, Math.min(onlinePage, maxOnlinePage));

        int maxInvitePage = Math.max(0, (data.pendingInvites.size() - 1) / INVITES_PER_PAGE);
        invitePage = Math.max(0, Math.min(invitePage, maxInvitePage));
    }

    private void rebuildButtons() {
        buttons.clear();
        if (panelW <= 0) return;

        // Top right Refresh button
        buttons.add(new ActionButton(
                panelX + panelW - 10 - 58, panelY + 8, 58, 19,
                "Làm Mới", true, 0xFF4F3823, 0xFF6B4C30, 0xFFC59B57,
                () -> sendAction(PartyViewData.Action.REFRESH, NIL_UUID)
        ));

        int bottomY = panelY + panelH - 25;
        String backLabel = returnBoardPos != null ? "Quay Lại" : "Đóng";
        buttons.add(new ActionButton(
                panelX + 10, bottomY, 64, 18,
                backLabel, true, 0xFF5A3D24, 0xFF785130, 0xFFD4AD6A,
                this::handleBackOrClose
        ));

        if (!data.inParty) {
            // Create Party button on left sheet
            int btnW = Math.min(126, leftW - 24);
            buttons.add(new ActionButton(
                    leftX + (leftW - btnW) / 2, contentTop + contentH - 30, btnW, 20,
                    "+ Tạo Party", true, 0xFF287344, 0xFF359457, 0xFF8BE0A8,
                    () -> sendAction(PartyViewData.Action.CREATE, NIL_UUID)
            ));

            // Pending invite pagination & buttons
            if (data.pendingInvites.size() > INVITES_PER_PAGE) {
                int maxP = (data.pendingInvites.size() - 1) / INVITES_PER_PAGE;
                buttons.add(new ActionButton(rightX + rightW - 38, contentTop + 4, 14, 12,
                        "<", invitePage > 0, 0xFF5A3D24, 0xFF785130, 0xFFC59B57,
                        () -> { invitePage = Math.max(0, invitePage - 1); rebuildButtons(); }));
                buttons.add(new ActionButton(rightX + rightW - 21, contentTop + 4, 14, 12,
                        ">", invitePage < maxP, 0xFF5A3D24, 0xFF785130, 0xFFC59B57,
                        () -> { invitePage = Math.min(maxP, invitePage + 1); rebuildButtons(); }));
            }

            int start = invitePage * INVITES_PER_PAGE;
            int end = Math.min(data.pendingInvites.size(), start + INVITES_PER_PAGE);
            int rowY = contentTop + 23;
            for (int i = start; i < end; i++) {
                PartyViewData.InviteView inv = data.pendingInvites.get(i);
                int denyW = 42;
                int accW = 46;
                int btnY = rowY + 18;
                buttons.add(new ActionButton(
                        rightX + rightW - 10 - denyW, btnY, denyW, 14,
                        "Từ Chối", true, 0xFF7D2E2E, 0xFF9E3B3B, 0xFFD98484,
                        () -> sendAction(PartyViewData.Action.DENY_INVITE, inv.partyId)
                ));
                buttons.add(new ActionButton(
                        rightX + rightW - 10 - denyW - 4 - accW, btnY, accW, 14,
                        "Đồng Ý", true, 0xFF287344, 0xFF359457, 0xFF8BE0A8,
                        () -> sendAction(PartyViewData.Action.ACCEPT_INVITE, inv.partyId)
                ));
                rowY += 38;
            }
        } else {
            // Leave & optional Disband buttons
            int curRight = panelX + panelW - 10;
            if (data.isLeader) {
                boolean confirming = System.currentTimeMillis() < confirmDisbandUntilMs;
                int disW = 64;
                buttons.add(new ActionButton(
                        curRight - disW, bottomY, disW, 18,
                        confirming ? "Xác Nhận?" : "Giải Tán", true,
                        confirming ? 0xFFA62626 : 0xFF692424,
                        0xFFBD2E2E,
                        confirming ? 0xFFFFDF78 : 0xFFCC7070,
                        () -> {
                            long now = System.currentTimeMillis();
                            if (now < confirmDisbandUntilMs) {
                                confirmDisbandUntilMs = 0L;
                                sendAction(PartyViewData.Action.DISBAND, NIL_UUID);
                            } else {
                                confirmDisbandUntilMs = now + 4000L;
                                rebuildButtons();
                            }
                        }
                ));
                curRight -= disW + 5;
            }
            int leaveW = 62;
            buttons.add(new ActionButton(
                    curRight - leaveW, bottomY, leaveW, 18,
                    "Rời Party", true, 0xFF7C4A22, 0xFF9A5C2B, 0xFFD6A86C,
                    () -> sendAction(PartyViewData.Action.LEAVE, NIL_UUID)
            ));

            // Members pagination
            if (data.members.size() > MEMBERS_PER_PAGE) {
                int maxP = (data.members.size() - 1) / MEMBERS_PER_PAGE;
                buttons.add(new ActionButton(leftX + leftW - 38, contentTop + 4, 14, 12,
                        "<", memberPage > 0, 0xFF5A3D24, 0xFF785130, 0xFFC59B57,
                        () -> { memberPage = Math.max(0, memberPage - 1); rebuildButtons(); }));
                buttons.add(new ActionButton(leftX + leftW - 21, contentTop + 4, 14, 12,
                        ">", memberPage < maxP, 0xFF5A3D24, 0xFF785130, 0xFFC59B57,
                        () -> { memberPage = Math.min(maxP, memberPage + 1); rebuildButtons(); }));
            }

            // Member row inline action buttons (leader only)
            if (data.isLeader) {
                int mStart = memberPage * MEMBERS_PER_PAGE;
                int mEnd = Math.min(data.members.size(), mStart + MEMBERS_PER_PAGE);
                int rowY = contentTop + 22;
                for (int i = mStart; i < mEnd; i++) {
                    PartyViewData.MemberView m = data.members.get(i);
                    if (!m.leader) {
                        int kickW = 32;
                        int proW = 36;
                        buttons.add(new ActionButton(
                                leftX + leftW - 10 - kickW, rowY + 2, kickW, 13,
                                "Đuổi", true, 0xFF7D2E2E, 0xFFA33B3B, 0xFFD98484,
                                () -> sendAction(PartyViewData.Action.KICK, m.uuid)
                        ));
                        buttons.add(new ActionButton(
                                leftX + leftW - 10 - kickW - 3 - proW, rowY + 2, proW, 13,
                                "Phong", true, 0xFF8C6420, 0xFFB07E28, 0xFFE8C675,
                                () -> sendAction(PartyViewData.Action.PROMOTE, m.uuid)
                        ));
                    }
                    rowY += 19;
                }

                // Online player list pagination & Invite buttons
                if (filteredOnline.size() > ONLINE_PER_PAGE) {
                    int maxP = (filteredOnline.size() - 1) / ONLINE_PER_PAGE;
                    buttons.add(new ActionButton(rightX + rightW - 38, contentTop + 4, 14, 12,
                            "<", onlinePage > 0, 0xFF5A3D24, 0xFF785130, 0xFFC59B57,
                            () -> { onlinePage = Math.max(0, onlinePage - 1); rebuildButtons(); }));
                    buttons.add(new ActionButton(rightX + rightW - 21, contentTop + 4, 14, 12,
                            ">", onlinePage < maxP, 0xFF5A3D24, 0xFF785130, 0xFFC59B57,
                            () -> { onlinePage = Math.min(maxP, onlinePage + 1); rebuildButtons(); }));
                }

                boolean isFull = data.members.size() >= data.maxPartySize;
                int oStart = onlinePage * ONLINE_PER_PAGE;
                int oEnd = Math.min(filteredOnline.size(), oStart + ONLINE_PER_PAGE);
                int oRowY = contentTop + 42;
                for (int i = oStart; i < oEnd; i++) {
                    PartyViewData.OnlinePlayerView op = filteredOnline.get(i);
                    int invW = op.alreadyInvited ? 40 : 34;
                    boolean canInv = !isFull && !op.alreadyInvited;
                    buttons.add(new ActionButton(
                            rightX + rightW - 10 - invW, oRowY + 2, invW, 14,
                            op.alreadyInvited ? "Đã mời" : "Mời", canInv,
                            0xFF287344, 0xFF359457, 0xFF8BE0A8,
                            () -> sendAction(PartyViewData.Action.INVITE, op.uuid)
                    ));
                    oRowY += 20;
                }
            }
        }
    }

    private void handleBackOrClose() {
        if (returnBoardPos != null) {
            PacketByteBuf buf = PacketByteBufs.create();
            buf.writeBlockPos(returnBoardPos);
            buf.writeInt(returnSlot);
            ClientPlayNetworking.send(QuestNetworking.REOPEN_BOARD_C2S, buf);
        }
        this.close();
    }

    private void sendAction(PartyViewData.Action action, UUID targetUuid) {
        PacketByteBuf buf = PacketByteBufs.create();
        buf.writeEnumConstant(action);
        buf.writeUuid(targetUuid == null ? NIL_UUID : targetUuid);
        ClientPlayNetworking.send(QuestNetworking.PARTY_ACTION_C2S, buf);
    }

    @Override
    public void render(DrawContext ctx, int mouseX, int mouseY, float delta) {
        // Reset confirm disband button label once expired
        if (confirmDisbandUntilMs > 0L && System.currentTimeMillis() >= confirmDisbandUntilMs) {
            confirmDisbandUntilMs = 0L;
            rebuildButtons();
        }

        // Catch search field edits immediately
        if (searchField != null && searchField.isVisible() && !searchField.getText().equals(lastSearch)) {
            lastSearch = searchField.getText();
            onlinePage = 0;
            refreshFilteredOnline();
            rebuildButtons();
        }

        // Warm translucent dark backdrop matching QuestBoardScreen / QuestDetailScreen
        ctx.fill(0, 0, this.width, this.height, 0xB0130C07);
        MedievalUiHelper.drawWoodPanel(ctx, panelX, panelY, panelW, panelH);

        // Header ribbon
        String headerTitle;
        if (!data.inParty) {
            headerTitle = "✦ TỔ ĐỘI (PARTY) • CHƯA THAM GIA ✦";
        } else {
            headerTitle = "✦ TỔ ĐỘI (" + data.members.size() + "/" + data.maxPartySize + ") • "
                    + (data.isLeader ? "ĐỘI TRƯỞNG" : "THÀNH VIÊN") + " ✦";
        }
        int ribbonW = Math.min(panelW - 86, this.textRenderer.getWidth(headerTitle) + 22);
        MedievalUiHelper.drawRibbon(ctx, this.textRenderer, panelX + 10, panelY + 8, ribbonW, 19,
                headerTitle, 0xFF3E2616, 0xFFC59B57, 0xFFFFEAB5);

        // Two parchment sheets
        MedievalUiHelper.drawParchmentSheet(ctx, leftX, contentTop, leftW, contentH);
        MedievalUiHelper.drawParchmentSheet(ctx, rightX, contentTop, rightW, contentH);

        if (!data.inParty) {
            renderNoPartyView(ctx);
        } else {
            renderInPartyView(ctx);
        }

        // Feedback strip above bottom bar
        if (data.feedbackMessage != null && !data.feedbackMessage.isEmpty()) {
            int fCol = data.feedbackError ? 0xFFFF9C9C : 0xFF9DF2B0;
            String trimmed = this.textRenderer.trimToWidth(data.feedbackMessage, panelW - 24);
            ctx.drawCenteredTextWithShadow(this.textRenderer, trimmed, panelX + panelW / 2, panelY + panelH - 36, fCol);
        }

        // Keybind hint when not in party
        if (!data.inParty) {
            String hint = "Phím tắt mở nhanh: [" + NoticeBoardQuestsClient.getOpenPartyKeyLabel() + "]";
            ctx.drawText(this.textRenderer, hint,
                    panelX + panelW - 12 - this.textRenderer.getWidth(hint),
                    panelY + panelH - 20, 0xFFD9C08B, true);
        }

        // Draw medieval buttons
        for (ActionButton btn : buttons) {
            boolean hovered = btn.enabled && MedievalUiHelper.isInside(mouseX, mouseY, btn.x, btn.y, btn.w, btn.h);
            MedievalUiHelper.drawMedievalButton(ctx, this.textRenderer,
                    btn.x, btn.y, btn.w, btn.h, btn.label,
                    hovered, btn.enabled, btn.baseFill, btn.hoverFill, btn.borderColor);
        }

        // Draw widgets (searchField)
        super.render(ctx, mouseX, mouseY, delta);

        // Manual placeholder for searchField so it works safely on all MC 1.20.x versions
        if (searchField != null && searchField.isVisible() && !searchField.isFocused() && searchField.getText().isEmpty()) {
            ctx.drawText(this.textRenderer, "Tìm tên người chơi...",
                    searchField.getX() + 5, searchField.getY() + 4, 0xFF9E9484, false);
        }
    }

    private void renderNoPartyView(DrawContext ctx) {
        // Left sheet: create party info
        ctx.drawText(this.textRenderer, "Lập Party Mới", leftX + 8, contentTop + 7, 0xFF3E220F, false);
        ctx.fill(leftX + 8, contentTop + 18, leftX + leftW - 8, contentTop + 19, 0x666A4A28);

        String desc = "Tạo tổ đội để làm nhiệm vụ chung và tự động chia thưởng.\n\n"
                + "• Xu Vàng/Bạc/Đồng quy về Xu Đồng (1V=10B=100đ) rồi chia đều cho thành viên online.\n"
                + "• Số xu lẻ & XP dư dồn cho Đội trưởng.\n"
                + "• Nhận nhiệm vụ & săn quái đồng bộ cả nhóm.";
        MedievalUiHelper.drawWrappedText(ctx, this.textRenderer, desc,
                leftX + 9, contentTop + 24, leftW - 18, 0xFF422915, 10, 8);

        String capNote = "Tối đa: " + data.maxPartySize + " thành viên";
        int cw = this.textRenderer.getWidth(capNote);
        ctx.drawText(this.textRenderer, capNote, leftX + (leftW - cw) / 2, contentTop + contentH - 42, 0xFF6B4A2B, false);

        // Right sheet: pending invites
        ctx.drawText(this.textRenderer, "Lời Mời (" + data.pendingInvites.size() + ")", rightX + 8, contentTop + 7, 0xFF3E220F, false);
        ctx.fill(rightX + 8, contentTop + 18, rightX + rightW - 8, contentTop + 19, 0x666A4A28);

        if (data.pendingInvites.isEmpty()) {
            String empty = "Chưa có lời mời nào.";
            int ew = this.textRenderer.getWidth(empty);
            ctx.drawText(this.textRenderer, empty, rightX + (rightW - ew) / 2, contentTop + contentH / 2 - 4, 0xFF7D6346, false);
            return;
        }

        int elapsedSec = (int) Math.max(0L, (System.currentTimeMillis() - dataReceivedAtMs) / 1000L);
        int start = invitePage * INVITES_PER_PAGE;
        int end = Math.min(data.pendingInvites.size(), start + INVITES_PER_PAGE);
        int rowY = contentTop + 23;
        for (int i = start; i < end; i++) {
            PartyViewData.InviteView inv = data.pendingInvites.get(i);
            ctx.fill(rightX + 6, rowY, rightX + rightW - 6, rowY + 35, 0xFFDFCCA4);
            ctx.drawBorder(rightX + 6, rowY, rightW - 12, 35, 0xFFA68452);

            String invName = this.textRenderer.trimToWidth(inv.inviterName, rightW - 56);
            ctx.drawText(this.textRenderer, invName, rightX + 10, rowY + 5, 0xFF2B180A, false);

            int secLeft = Math.max(0, inv.remainingSeconds - elapsedSec);
            String timer = secLeft > 0 ? (secLeft + "s") : "Hết hạn";
            int timerColor = secLeft > 0 ? 0xFF9C5418 : 0xFF9C2222;
            ctx.drawText(this.textRenderer, timer,
                    rightX + rightW - 10 - this.textRenderer.getWidth(timer), rowY + 5, timerColor, false);

            ctx.drawText(this.textRenderer, inv.memberCount + "/" + inv.maxSize + " tv",
                    rightX + 10, rowY + 21, 0xFF5D4226, false);
            rowY += 38;
        }
    }

    private void renderInPartyView(DrawContext ctx) {
        // Left sheet: members
        String mTitle = "Thành Viên (" + data.members.size() + "/" + data.maxPartySize + ")";
        ctx.drawText(this.textRenderer, mTitle, leftX + 8, contentTop + 7, 0xFF3E220F, false);
        ctx.fill(leftX + 8, contentTop + 18, leftX + leftW - 8, contentTop + 19, 0x666A4A28);

        int mStart = memberPage * MEMBERS_PER_PAGE;
        int mEnd = Math.min(data.members.size(), mStart + MEMBERS_PER_PAGE);
        int rowY = contentTop + 22;
        for (int i = mStart; i < mEnd; i++) {
            PartyViewData.MemberView m = data.members.get(i);
            int cardBg = m.online ? 0xFFE6D4AE : 0xFFD4C5A6;
            int cardBorder = m.leader ? 0xFFC5963D : 0xFF9E8055;
            ctx.fill(leftX + 6, rowY, leftX + leftW - 6, rowY + 17, cardBg);
            ctx.drawBorder(leftX + 6, rowY, leftW - 12, 17, cardBorder);

            // Online dot
            ctx.fill(leftX + 10, rowY + 6, leftX + 14, rowY + 10, m.online ? 0xFF2FA34B : 0xFF7D756D);

            String prefix = m.leader ? "★ " : "";
            String suffix = m.self ? " (bạn)" : "";
            int reservedRight = (data.isLeader && !m.leader) ? 80 : 54;
            String displayName = this.textRenderer.trimToWidth(prefix + m.name + suffix, leftW - 26 - reservedRight);
            ctx.drawText(this.textRenderer, displayName, leftX + 18, rowY + 4, m.online ? 0xFF26160A : 0xFF665A4D, false);

            if (m.leader) {
                String tag = "Đội trưởng";
                ctx.drawText(this.textRenderer, tag,
                        leftX + leftW - 10 - this.textRenderer.getWidth(tag), rowY + 4, 0xFF8C5D16, false);
            } else if (!data.isLeader) {
                String st = m.online ? "Online" : "Offline";
                ctx.drawText(this.textRenderer, st,
                        leftX + leftW - 10 - this.textRenderer.getWidth(st), rowY + 4,
                        m.online ? 0xFF24783B : 0xFF70655B, false);
            }
            rowY += 19;
        }

        String splitFoot = "Online: " + data.onlineCount + " • Dư dồn Đội trưởng";
        ctx.drawText(this.textRenderer, splitFoot, leftX + 8, contentTop + contentH - 13, 0xFF5D4226, false);

        // Right sheet: invite list (leader) or rules (member)
        if (data.isLeader) {
            ctx.drawText(this.textRenderer, "Mời Người Chơi", rightX + 8, contentTop + 7, 0xFF3E220F, false);
            ctx.fill(rightX + 8, contentTop + 18, rightX + rightW - 8, contentTop + 19, 0x666A4A28);

            if (data.members.size() >= data.maxPartySize) {
                String full = "Party đã đầy (" + data.maxPartySize + "/" + data.maxPartySize + ").";
                ctx.drawText(this.textRenderer, full, rightX + 8, contentTop + contentH - 13, 0xFF8E2B2B, false);
            }

            if (filteredOnline.isEmpty()) {
                String empty = "Không có người chơi rảnh.";
                int ew = this.textRenderer.getWidth(empty);
                ctx.drawText(this.textRenderer, empty, rightX + (rightW - ew) / 2, contentTop + 82, 0xFF7D6346, false);
            } else {
                int oStart = onlinePage * ONLINE_PER_PAGE;
                int oEnd = Math.min(filteredOnline.size(), oStart + ONLINE_PER_PAGE);
                int oRowY = contentTop + 42;
                for (int i = oStart; i < oEnd; i++) {
                    PartyViewData.OnlinePlayerView op = filteredOnline.get(i);
                    ctx.fill(rightX + 6, oRowY, rightX + rightW - 6, oRowY + 18, 0xFFE6D4AE);
                    ctx.drawBorder(rightX + 6, oRowY, rightW - 12, 18, 0xFFA68452);

                    int resR = op.alreadyInvited ? 52 : 46;
                    String pName = this.textRenderer.trimToWidth(op.name, rightW - 18 - resR);
                    ctx.drawText(this.textRenderer, pName, rightX + 10, oRowY + 5, 0xFF26160A, false);
                    oRowY += 20;
                }
            }
        } else {
            ctx.drawText(this.textRenderer, "Quy Tắc Tổ Đội", rightX + 8, contentTop + 7, 0xFF3E220F, false);
            ctx.fill(rightX + 8, contentTop + 18, rightX + rightW - 8, contentTop + 19, 0x666A4A28);
            String rules = "• Phần thưởng xu quy đổi về Xu Đồng (1V=10B=100đ) và chia đều cho thành viên online.\n\n"
                    + "• Xu lẻ & XP dư luôn dồn cho Đội trưởng.\n\n"
                    + "• Tiến độ Săn Quái chia sẻ cho cả nhóm.\n\n"
                    + "• Chỉ Đội trưởng mới mời/đuổi được thành viên.";
            MedievalUiHelper.drawWrappedText(ctx, this.textRenderer, rules,
                    rightX + 9, contentTop + 24, rightW - 18, 0xFF422915, 9, 11);

            String ld = "Đội trưởng: " + this.textRenderer.trimToWidth(data.leaderName, rightW - 76);
            ctx.drawText(this.textRenderer, ld, rightX + 8, contentTop + contentH - 13, 0xFF8C5D16, false);
        }
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (super.mouseClicked(mouseX, mouseY, button)) {
            return true;
        }
        if (button == 0) {
            for (ActionButton btn : buttons) {
                if (btn.enabled && MedievalUiHelper.isInside(mouseX, mouseY, btn.x, btn.y, btn.w, btn.h)) {
                    MinecraftClient.getInstance().getSoundManager().play(
                            PositionedSoundInstance.master(SoundEvents.UI_BUTTON_CLICK, 1.0f));
                    btn.onClick.run();
                    return true;
                }
            }
        }
        return false;
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if (searchField != null && searchField.isVisible() && searchField.isFocused()) {
            if (keyCode == GLFW.GLFW_KEY_ESCAPE) {
                this.close();
                return true;
            }
            if (searchField.keyPressed(keyCode, scanCode, modifiers)) {
                return true;
            }
            return true;
        }
        return super.keyPressed(keyCode, scanCode, modifiers);
    }

    @Override
    public boolean shouldPause() {
        return false;
    }
}
