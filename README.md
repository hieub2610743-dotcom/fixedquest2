# Medieval Notice Board Quests (Fabric 1.20.1)

Mod Minecraft **1.20.1** (Fabric Loader `0.20.1`, Fabric API `0.92.2+1.20.1`) sử dụng trực tiếp model 3D `notice_board.bbmodel` (57 khối, texture `256x256`) và 4 tờ giấy nhiệm vụ RPG trung cổ.

## Tính năng
- **Model 3D Blockbench gốc** render bằng `BlockEntityRenderer` (không cần GeckoLib), tự phát sáng 2 lõi đèn lồng vào ban đêm.
- **Multi-block 3×2**: click trực tiếp từng tờ giấy dán trên bảng để mở chi tiết nhiệm vụ (`QuestDetailScreen`), click khung gỗ để mở tổng quan bảng (`QuestBoardScreen`).
- **Dán ngẫu nhiên 1–3 tờ nhiệm vụ** (cho phép trùng loại), reset sau **24 giờ thực** (lưu NBT).
- **Hệ thống 5 hạng `D < C < B < A < S`**: kích hoạt **D, C, B** (27 nhiệm vụ Săn Quái / Thu Thập / Giải Đố), **62 nhiệm vụ Relic hạng A**, và **4 nhiệm vụ Boss hạng S** tích hợp `bosses_of_mass_destruction` (`void_blossom`, `lich`, `gauntlet`, `obsidilith`) kèm poster riêng `textures/quest/s_rank.png`.
- **5 cơ chế giải đố khác nhau**: Trắc nghiệm A/B/C/D, Mật mã số/logic, Mật mã Caesar động theo seed, Dâng vật phẩm ẩn theo thơ, Khám phá Biome manh mối, và Chuỗi 3 câu hỏi Học giả.
- **Tích hợp tiền xu (`smp_currency`)**: trả thưởng bằng **Xu Đồng / Xu Bạc / Xu Vàng / Xu Bạch Kim** (`smp_currency:copper_coin`, `silver_coin`, `gold_coin`, `platinum_coin`, giữ nguyên XP) — hạng **D**: 5–9đ, **C**: 9–13đ, **B**: 13–17đ, **A**: 1 Vàng + 0–5 Bạc, **S**: 1–2 Bạch Kim **mỗi thành viên online** (không chia nhỏ).
- **UI RPG Fantasy Medieval**: khung gỗ sồi nẹp đồng đinh tán, giấy da cổ, huy hiệu hạng màu kim loại/ngọc, icon xu đồng thưởng kèm tooltip và đồng hồ đếm ngược 24H trực tiếp.

## Cách build trên GitHub Actions
1. Giải nén file ZIP và push toàn bộ nội dung lên repository GitHub mới (nhánh `main`).
2. Vào tab **Actions** → chọn **Build Fabric Mod** → nhấn **Run workflow** (hoặc tự build khi push).
3. Tải artifact **`notice-board-quests-1.20.1`** (`.jar`) bỏ vào thư mục `mods/` (cần cài kèm **Fabric API** cho MC 1.20.1 và **SMP Currency** `smp_currency`).

> **Lưu ý `loader_version`**: Trong `gradle.properties` đang đặt `loader_version=0.20.1` đúng theo yêu cầu. Nếu Fabric Maven báo không tìm thấy bản `0.20.1`, chỉ cần sửa dòng đó sang bản Fabric Loader hợp lệ trên Maven (ví dụ `0.16.10`) rồi chạy lại workflow. `fabric.mod.json` dùng `>=0.15.0` nên JAR vẫn tương thích bình thường.

## Cách lấy Bảng Nhiệm Vụ
Không thể chế tạo bằng bàn chế tạo. Chỉ lấy được qua:
- Creative tab **Functional Blocks**
- Lệnh: `/give @s noticeboardquests:notice_board`

## Lệnh tiện ích
- `/questboard log` — xem tiến độ các nhiệm vụ đang nhận.
- `/questboard check` — kiểm tra ngay điều kiện nhiệm vụ tìm vùng đất (biome).
- `/questboard info` — xem số tờ dán và thời gian đếm ngược reset của bảng đang nhìn.
- `/questboard reset` *(OP)* — reset và roll lại ngay nhiệm vụ trên bảng đang nhìn.

## Bật hạng A, S và Relic khi cập nhật
Thêm nhiệm vụ vào `a_rank.json`, `s_rank.json`, `relic.json` trong `src/main/resources/data/noticeboardquests/quests/` rồi chỉnh `config/noticeboardquests.json` (tự sinh khi chạy game lần đầu):
```json
{
  "resetHours": 24,
  "minQuests": 1,
  "maxQuests": 3,
  "allowDuplicateCategory": true,
  "categoryWeights": { "SLAY": 35, "GATHER": 35, "RIDDLE": 30, "RELIC": 4 },
  "rankWeights": { "D": 40, "C": 28, "B": 17, "A": 10, "S": 5 }
}
```

## Hệ thống Party UI (không cần lệnh)
- **Mở giao diện Party:**
  - Nhấn phím tắt **`O`** (có thể đổi trong *Controls* → *Medieval Notice Board* / *Bảng Nhiệm Vụ*).
  - Hoặc bấm nút **`Party`** ngay trên Bảng Nhiệm Vụ (`QuestBoardScreen`) và trang Chi Tiết Nhiệm Vụ (`QuestDetailScreen`).
- **Thao tác hoàn toàn bằng nút bấm:** Tạo Party, mời người chơi online (có ô lọc tên), Đồng ý / Từ chối lời mời (hết hạn sau 60 giây), Phong Đội trưởng, Đuổi thành viên, Rời Party, Giải tán (xác nhận 2 bước), tự cập nhật live khi đang mở UI.
- **Đồng bộ & chia thưởng:**
  - Nhận nhiệm vụ tự động đồng bộ cho thành viên online chưa hoàn thành cùng tờ nhiệm vụ.
  - Tiến độ **Săn Quái (SLAY)** chia sẻ cho cả nhóm online (bật/tắt bằng `sharePartySlayProgress`).
  - Trả nhiệm vụ quy đổi xu theo đúng `smp_currency` (**1 Vàng = 10 Bạc = 100 Xu Đồng**), chia đều Xu Đồng & XP cho các thành viên online chưa hoàn thành; phần dư dồn cho Đội trưởng (hoặc người trả nhiệm vụ nếu Đội trưởng offline/đã hoàn thành).
- **Cấu hình mới trong `config/noticeboardquests.json`:**
  - `"maxPartySize": 6` *(giới hạn 2–16)*
  - `"sharePartySlayProgress": true`

## Hợp đồng Boss Hạng S (BOMD)
- **4 Boss được bảo vệ (`BossProtectionHandler`)**: `bosses_of_mass_destruction:void_blossom`, `bosses_of_mass_destruction:lich`, `bosses_of_mass_destruction:gauntlet`, `bosses_of_mass_destruction:obsidilith`.
- Chỉ người chơi **đang ở trong Party** và **đang giữ nhiệm vụ hạng S tương ứng chưa hoàn thành mục tiêu** mới gây được sát thương lên 4 boss này (tính cả sát thương từ thú nuôi, đạn/tên, vùng thuốc và TNT). Lệnh `/kill` (`BYPASSES_INVULNERABILITY`) vẫn hoạt động bình thường.
- **Quy tắc Party hạng S (Phương án B):**
  - Chỉ **Đội trưởng Party** mới nhận được quest hạng S (tự đồng bộ sang cả thành viên online lẫn offline).
  - Tiến độ hạ boss tính cho cả thành viên offline (nếu vào lại trước khi trả quest vẫn đủ điều kiện).
  - Khi trả quest: **chỉ thành viên đang online** nhận 1–2 `smp_currency:platinum_coin` + full XP; thành viên offline bị đánh dấu hoàn thành để tránh nhận thưởng lẻ sau đó.
- **Lưu ý config cũ**: Nếu máy/server đã có `config/noticeboardquests.json`, hãy đổi `"S": 5` (hoặc xóa file config cũ để mod tự sinh lại).
