# DESIGN.md — Turbo Android

Quy ước giao diện của app Android (Jetpack Compose) trong `app/`. Mã token và thành phần dùng
chung nằm ở `app/src/main/java/vn/trungthanh/turboandroid/Ui.kt` và `DesignSystem.kt`.

## 1. Sản phẩm và hướng thiết kế

Turbo Android là bàn điều khiển trên tablet cho các agent lập trình (Claude Code, Codex,
Antigravity, OpenCode) chạy ngay trên máy: chat với agent, xem tệp, Git, terminal, thống kê,
xem trước web. Người dùng là một lập trình viên người Việt, dùng tablet 13" cả ngang lẫn dọc,
làm việc nhiều giờ liền.

Đây là giao diện để **làm việc** (Operate), không phải để trưng bày. Vì vậy:

- **Giao diện lùi lại, nội dung và agent nổi lên.** Khung app chỉ dùng sắc độ xám của theme.
  Màu chỉ xuất hiện khi mang nghĩa: màu agent để nhận ra agent, xanh/vàng/đỏ cho trạng thái,
  màu nhấn cho đúng một hành động chính.
- **Phân tầng bằng nền, không bằng viền.** Ba vùng: thanh điều hướng và bảng bên (`PanelBg`),
  vùng nội dung (`ObsidianBg`), bề mặt nổi (`CardSurface`, `ElevatedSurface`). Viền chỉ dành cho
  "giếng" (ô nhập, khối mã) và trạng thái cần cảnh báo.
- **Chữ làm việc phân cấp.** Phân cấp bằng cỡ và độ đậm, không bằng hộp, không bằng in hoa.
- App có 13 bộ màu (theme) do người dùng chọn. Mọi thứ phải đẹp trên cả theme tối lẫn sáng,
  nên **không viết cứng mã màu**; chỉ dùng token màu.

## 2. Token

### Cỡ chữ: `TextSize`

| Token | sp | lineHeight tối thiểu | Dùng cho |
|---|---|---|---|
| `TextSize.caption` | 12 | 16 | dòng phụ, chú thích, tiêu đề nhóm, giờ, bộ đếm, huy hiệu |
| `TextSize.body` | 14 | 19 | chữ giao diện mặc định, chữ trên nút/chip, tên hàng |
| `TextSize.reading` | 16 | 22 | nội dung để đọc: tin nhắn chat, văn bản dài |
| `TextSize.title` | 18 | 23 | tiêu đề màn hình, tiêu đề hộp thoại, số liệu |
| `TextSize.display` | 24 | 30 | số liệu chính hiếm hoi |

`TextSize.micro` (= caption) và `TextSize.label` (= body) là bí danh cũ, đã `@Deprecated`, sẽ bỏ;
code mới không dùng. Không dùng `N.sp` trực tiếp cho `fontSize`. Không chữ nào dưới 12sp ở bất kỳ
thiết lập nào (cỡ chữ hệ thống, chế độ gọn).

### Độ đậm

- `FontWeight.Normal`: mặc định.
- `FontWeight.Medium`: chữ trên điều khiển, mục đang chọn, nhấn nhẹ.
- `FontWeight.SemiBold`: tiêu đề. Không dùng `Bold` trở lên.

### Phông

- `AppFont` (Be Vietnam Pro) là mặc định, không cần ghi.
- `MonoFont` (JetBrains Mono) **chỉ** cho: mã, lệnh shell, đường dẫn tệp, tên nhánh, hash/ID,
  số phiên bản, cổng, và cột số trong bảng. Câu chữ tiếng Việt, nhãn, tên phiên, trạng thái:
  không dùng mono.
- Dựng `TextStyle` luôn bằng `AppTextStyle.copy(...)`.

### Bo góc: `Radius`

`Radius.xs` 4 (ô đánh dấu), `Radius.sm` 6 (huy hiệu, chip, nút nhỏ), `Radius.md` 10 (nút, ô nhập,
hàng, thẻ), `Radius.lg` 16 (hộp thoại, bong bóng tin nhắn). Không dùng số khác.

### Khoảng cách

Lưới 4dp: 4, 8, 12, 16, 24, 32. Lề bảng bên 12; lề thẻ 16; giữa các phần tử liên quan 8;
giữa các nhóm 24.

**Vùng chạm (một quy tắc duy nhất):**

| Điều khiển | Vùng chạm |
|---|---|
| Mặc định: nút, `AppIconButton`, hàng, ô nhập, công tắc, ô đánh dấu | **44dp** |
| `ChoiceChip`, `PickerButton` (nằm trong nhóm/thanh, có khoảng cách 8dp) | 40dp |
| Nút icon phụ trong hàng dày đặc (hàng tệp, tin nhắn agent, hàng đợi), cách điều khiển kế bên ≥ 8dp | 36dp |
| `AppButton(compact = true)` | nhìn thấy 36dp, vùng chạm vẫn 44dp |

Không có ngoại lệ nào dưới 36dp. Công tắc, ô đánh dấu: chạm được cả dòng.

**Chế độ gọn** chỉ bớt khoảng đệm: `LocalSpacing` (hệ số 0,75) mà các primitive trong Ui.kt đọc;
trong màn hình dùng `12.dp.spaced` cho padding/khoảng cách. `Density` không đổi, nên chế độ gọn
không bao giờ bớt cỡ chữ hay vùng chạm. Không dùng `.spaced` cho kích thước vùng chạm.

### Màu

| Token | Vai trò |
|---|---|
| `ObsidianBg` | nền vùng nội dung chính |
| `PanelBg` | nền thanh điều hướng, bảng bên, hộp thoại |
| `CardSurface` | bề mặt thẻ đặt trên nền |
| `ElevatedSurface` | nền nút thường, mục đang chọn |
| `CodeSurface` | "giếng": ô nhập, khối mã (luôn có viền mảnh) |
| `Hairline` | đường kẻ ngăn vùng |
| `TextPrimary` / `TextSecondary` / `TextMuted` | chữ chính / phụ / mờ |
| `ClaudeAmber` | **màu nhấn của theme** (tên cũ; không phải "màu của Claude") |
| `OnAccent` | chữ/icon đặt trên nền màu nhấn |
| `StatusGreen` / `StatusAmber` / `DangerRed` | trạng thái |
| `agentVisualFor(id).tint` | màu nhận diện agent |

Quy tắc dùng màu:

- **Màu nhấn** chỉ cho: nút `Primary`, công tắc đang bật, ô đánh dấu đang chọn, con trỏ và viền
  ô nhập đang focus, liên kết, icon mục đang chọn ở thanh điều hướng, thanh tiến trình. Không dùng
  làm nền nhạt hay viền cho thẻ, chip.
- **Tương phản:** `OnAccent` là đen hoặc trắng, bên nào tương phản cao hơn với màu nhấn (đen khi
  độ sáng accent > 0,179). Mọi cặp chữ/nền, kể cả màu trạng thái làm chữ và chữ trên
  `CodeSurface`, đạt 4,5:1 ở cả 24 biến thể theme; `ensureReadable` lo việc đó, không ai tự đặt
  màu riêng. Màu nhấn và rãnh công tắc cần 3:1 với bề mặt. Màu agent có bản cho theme sáng.
- **Không chỉ bằng màu:** trạng thái lỗi không bao giờ chỉ là `StatusDot`; kèm `Badge` hoặc icon
  và tên đọc được. Trạng thái bình thường có thể không hiện gì.
- **Đang chọn** = nền `ElevatedSurface` + chữ `TextPrimary`. Không viền màu, không nền pha màu.
- **Màu agent** chỉ ở chấm tròn cạnh tên agent (`StatusDot`, `AgentTagChip`, tham số `dot`).
  Không tô viền hay nền của thẻ theo màu agent.
- **Màu trạng thái** chỉ ở chấm, `Badge`, icon trạng thái, dòng diff, và viền của thẻ cảnh báo.
- Không viết `X.copy(alpha = 0.1xf)` để làm nền "pha màu" cho điều khiển.

## 3. Thành phần dùng chung (Ui.kt)

Dùng các thành phần này thay cho `Box/Row + clip + background + border + clickable` tự dựng.

| Thành phần | Dùng khi |
|---|---|
| `AppButton(label, onClick, kind, icon, enabled, compact, loading)` | mọi nút có chữ. `compact`: nhìn thấy 36dp, vùng chạm 44dp. `kind`: `Primary` (một nút mỗi vùng), `Tonal` (mặc định), `Ghost` (chỉ chữ), `Danger` |
| `AppIconButton(icon, onClick, tint, size, iconSize, selected, enabled, contentDescription)` | nút chỉ có icon; không viền, không nền. **Luôn truyền `contentDescription`** (tên cho TalkBack, hiện gợi ý khi nhấn giữ) |
| `PickerButton(label, onClick, icon, dot, mono, enabled, maxWidth, color)` | mở bộ chọn dự án, nhánh, model, chế độ (chữ + mũi tên). `color` tô icon + chữ khi trạng thái mang nghĩa (chế độ quyền nguy hiểm: `DangerRed`) |
| `ChoiceChip(label, selected, onClick, icon, dot, mono)` | tab, bộ lọc, chọn một trong nhiều (ngữ nghĩa `selectable`) |
| `Badge(text, color, mono)` | nhãn trạng thái nhỏ; chữ tự chỉnh cho đủ 4,5:1 |
| `SectionHeader(text, trailing)` | tiêu đề nhóm (chữ thường) |
| `ScreenTopBar(title, subtitle, leading, actions)` | thanh trên của màn hình có tiêu đề |
| `ListRow(title, onClick, subtitle, icon, dot, selected, mono, trailing)` | hàng trong danh sách |
| `MenuRow(label, onClick, icon, tint, hint)` | dòng trong `AppMenu` |
| `AppMenu(expanded, onDismiss) { MenuRow… }` | menu ⋮ neo vào nút: đặt nút và `AppMenu` chung một `Box` |
| `SettingRow(title, hint, onClick, control)` | một dòng cài đặt; `onClick` cho chạm cả dòng (công tắc: `{ onChange(!checked) }`) |
| `Metric(label, value, hint)` | một số liệu (nhãn trên, giá trị dưới) |
| `EmptyState(title, hint, icon, action)` | màn/khung trống |
| `ExpandableText(text, stateKey, collapsedLines = 2, color)` | mô tả dài trong hàng danh sách (skill, plugin): kẹp 2 dòng, "Xem thêm"/"Thu gọn" chỉ khi chữ bị cắt |
| `InlineNotice(text, kind, onDismiss, onRetry, action)` | thông báo tại chỗ. `kind = NoticeKind.Error` (thẻ viền đỏ, icon `Ic.ALERT`; truyền `onRetry` để có nút "Thử lại", đừng tự viết trong `action`), `Success` (một dòng có dấu tích), `Info` |
| `AppTextField(value, onValueChange, placeholder, singleLine, mono, icon, minHeight, enabled, keyboardOptions, keyboardActions, label, error, visualTransformation, prefix, focusRequester, textSize, trailing)` | ô nhập. `label` hiện trên ô và là tên TalkBack đọc cho ô; `focusRequester` để focus ô đầu biểu mẫu; `textSize = TextSize.reading` cho ô sửa văn bản dài; `error` = dòng đỏ dưới ô + viền đỏ; `visualTransformation = PasswordVisualTransformation()` cho token; `prefix` như `"http://127.0.0.1:"`. Focus: viền màu nhấn. `enabled = false` hiện như chữ thường |
| `AppCheckbox(checked, onCheckedChange, label, hint, enabled)` | ô đánh dấu, vùng chạm 44, có `label` thì chạm cả dòng |
| `AppDialog(title, onDismiss, subtitle, maxWidth, dismissOnOutside, scrollable, actions) { ... }` | hộp xác nhận và biểu mẫu. Cao tối đa 85% màn hình, hàng nút luôn hiện. `scrollable = true` khi nội dung chưa tự cuộn |
| `AppSwitch`, `StatusDot`, `HDivider`, `VDivider`, `SpinningRing`, `LineIcon` | như tên |
| `Modifier.surfaceCard(radius, bg, borderColor)` | bề mặt bo góc; mặc định không viền |
| `onColorFor(bg)` | chữ/icon đen hoặc trắng trên nền màu đặc bất kỳ (như `OnAccent`); không tự chép logic tương phản |
| `formatRelativeAge(ts)`, `formatDuration(ms)`, `formatTokenCount(n)` | bộ định dạng duy nhất cho tuổi ("5 phút", "vừa xong"), thời lượng ("3 phút 5 giây") và token ("12,3K") |

Một mẫu xuất hiện ở tệp thứ hai thì chuyển vào Ui.kt, không chép thành bản `private` (đã có
`InlineNotice`, nhãn ô nhập, ô mật khẩu/tiền tố, menu neo, ô đánh dấu: xoá các bản riêng).
Thứ chỉ một màn cần thì viết `private` trong tệp đó, theo đúng token.

## 4. Những thứ không làm

1. **Không thẻ lồng thẻ.** Trong một thẻ (`surfaceCard`) không đặt thêm bề mặt có nền khác;
   chia phần bằng khoảng trống hoặc `HDivider`. Ô nhập (giếng) trong thẻ thì được.
2. **Không bọc mọi thứ trong thẻ.** Danh sách là các `ListRow` đứng liền nhau. Cài đặt là các
   `SettingRow`. Nhóm phân cách bằng `SectionHeader` và khoảng trống. Thẻ chỉ dành cho một
   đối tượng rời cần khung (khối cấu hình một agent, yêu cầu duyệt, khối mã, bong bóng tin nhắn).
3. **Không viền cho nút, chip, tab, hàng danh sách.**
4. **Không "ô icon nền nhạt"** trước tiêu đề. Icon đứng trần, màu `TextSecondary`.
5. **Không in hoa, không giãn chữ.** Bỏ `.uppercase()`, bỏ `letterSpacing`, viết lại chuỗi
   in hoa thành chữ thường viết hoa đầu câu ("LỆNH MẪU NHANH" → "Lệnh mẫu").
6. **Không đánh số mục** ("1. Phiên đang mở" → "Phiên đang mở").
7. **Không mono làm dáng** (xem mục Phông).
8. **Không rải chấm tròn trang trí.** `StatusDot` chỉ khi nó báo trạng thái thật hoặc nhận diện agent.
9. **Không hộp thoại cho việc không cần chặn màn hình.**
10. **Không nhiều nút ngang hàng cùng trọng lượng.** Mỗi thanh công cụ: tối đa một nút `Primary`
    hoặc `Tonal` có chữ cho việc chính; còn lại là `AppIconButton` hoặc `Ghost`.

## 5. Mẫu bố cục

### Thanh trên của màn hình

Cao 56–60dp, nền `ObsidianBg`, có `HDivider` bên dưới. Trái sang phải: nút ẩn/hiện bảng bên
(`AppIconButton(Ic.SIDEBAR)`), các `PickerButton` ngữ cảnh (dự án, nhánh), tiêu đề hoặc các tab
(`ChoiceChip`), khoảng trống co giãn, các hành động (`AppIconButton`), rồi nhiều nhất một
`AppButton` có chữ.

### Bảng bên (danh sách)

Nền `PanelBg`, lề 12dp. Đầu bảng: tên bảng (`TextSize.body`, `SemiBold`) + vài `AppIconButton`.
Dưới là `SectionHeader` và các `ListRow`. Mục đang chọn có nền `ElevatedSurface`.

### Màn hình cài đặt / biểu mẫu

`ScreenTopBar` (có `Ic.SIDEBAR` khi bảng bên của hub đang thu), lề 24dp, cột nội dung
`widthIn(max = 760.dp)`. Mỗi nhóm: `SectionHeader`, rồi các `SettingRow`. Giữa các nhóm cách 24dp,
có thể thêm `HDivider`. Danh sách đối tượng (MCP, skill, plugin, lịch) = các hàng phẳng + `HDivider`.
Thanh trên tối đa một `Primary`; nút tải lại nằm trong ô cố định 44dp. Khối cấu hình của từng agent
là một thẻ `surfaceCard()` (không viền màu agent), bên trong chia bằng `HDivider`.

### Biểu mẫu

- Mọi ô có nhãn hiện rõ phía trên (`AppTextField(label = …)`); placeholder chỉ là ví dụ ("npx",
  "0 2 * * *"). Lỗi nằm dưới đúng ô (`error = …`).
- Dữ liệu chỉ đọc là chữ thường, không phải ô nhập bị khoá.
- Công tắc chỉ cho việc có hiệu lực ngay. Trong biểu mẫu áp dụng khi bấm Lưu, dùng `AppCheckbox`.
- Chọn nhiều = chip có dấu tích, không bao giờ chỉ là chấm màu.

### Trạng thái dữ liệu

Màn nào tải dữ liệu đều có bốn trạng thái tách bạch: **đang tải** (`SpinningRing` trong ô 44dp ở
thanh trên, hoặc hàng giữ chỗ), **trống** (`EmptyState` có hành động), **lỗi tải**
(`InlineNotice(Error)` + "Thử lại"; không hiện cùng lúc với trạng thái trống), **cũ** (giữ dữ liệu
cũ, ghi "Dữ liệu lúc HH:mm"). Không bao giờ hiện dữ liệu giả hay mặc định như thể là thật.

### Phản hồi sau thao tác

Công tắc, chip gọi mạng được đổi trước nhưng phải quay lại rõ ràng khi lỗi. Thông báo đặt cạnh thứ
vừa đổi (`InlineNotice`); lỗi của màn X không bao giờ vào dòng chat. Không báo thành công trước khi
máy chủ xác nhận.

### Số liệu và bảng

Số liệu: một `Row` các `Metric` cách nhau 24–32dp, không đóng khung từng ô. Bảng: hàng tiêu đề
chữ `TextMuted` cỡ `caption`, các hàng cách nhau bằng `HDivider`, cột số căn phải và dùng
`MonoFont` hoặc `fontFeatureSettings = "tnum"`.

### Trạng thái trống

`EmptyState(title, hint, icon)` đặt giữa vùng trống. `title` nói việc cần làm tiếp
("Chọn một tệp để xem"). `hint` tối đa một câu ngắn, hoặc bỏ.

### Hộp thoại và menu

- **Menu ⋮** là `AppMenu` neo vào nút mở nó, chứa các `MenuRow`, không dòng giải thích dưới mỗi
  mục. Không mở `AppDialog` làm menu.
- **`AppDialog`** chỉ cho xác nhận và biểu mẫu. Nút ở góc phải dưới: `Ghost` "Huỷ" rồi
  `Primary`/`Danger`.
- **Hộp biểu mẫu:** `dismissOnOutside = false`; giữ hộp mở trong lúc lưu (`Primary` có
  `loading`); lỗi hiện trong hộp, dưới ô liên quan; Enter gửi; focus ô đầu tiên. Biểu mẫu hơn
  khoảng 6 ô thì thành một trang.

### Màn Chat

- **Thanh trên:** nút bảng bên; tên phiên (`TextSize.title`, `SemiBold`) với đường dẫn làm việc
  bên dưới (`caption`, mono); khoảng trống; `PickerButton` model (có `dot` màu agent);
  `PickerButton` chế độ quyền (icon theo chế độ: khoá, sửa, tệp…; chỉ chế độ bỏ qua quyền mới
  dùng `Ic.SHIELD_ALERT` và `color = DangerRed`); các
  `AppIconButton` lịch sử, tìm, ⋮. Trạng thái kết nối: chỉ hiện khi **mất kết nối** hoặc đang nối
  lại (`Badge` màu trạng thái); đang nối bình thường thì không hiện gì.
- **Tin nhắn người dùng:** bong bóng căn phải, rộng tối đa 85%, nền `ElevatedSurface`,
  `Radius.lg`, không viền. Các thao tác (chép, sửa và gửi lại) là `Ghost` nhỏ nằm dưới bong bóng.
- **Tin nhắn agent:** không bong bóng. Dòng đầu: chấm màu agent + tên agent (`caption`,
  `TextMuted`), bên phải là nút chép (`AppIconButton` cỡ 36, hàng dày). Nội dung cỡ `reading`.
- **Bước công cụ:** mỗi bước một dòng, không thẻ: icon nhỏ, mô tả (lệnh thì mono), trạng thái
  ở cuối dòng. Nhóm nhiều bước gập lại được.
- **Yêu cầu duyệt:** một thẻ có viền theo mức rủi ro. Trong thẻ: tên việc, lệnh (giếng, mono),
  rồi hàng nút: `Primary` "Cho phép", `Ghost` "Từ chối".
- **Ô soạn tin:** một giếng duy nhất (`surfaceCard(bg = CodeSurface)`, `Radius.lg`). Bên trong:
  ô nhập nhiều dòng; hàng dưới gồm các `AppIconButton` (đính kèm, chụp màn hình, @, /) bên trái
  và bên phải là "Xếp hàng" (`Ghost`, compact) cùng nút gửi (nền màu nhấn, icon `OnAccent`).
  Không có nút nào có viền riêng.
- **Phiên trống:** `EmptyState` + ba câu lệnh mẫu là ba `ListRow` chạm được cả dòng.

## 6. Câu chữ

- Tiếng Việt, viết hoa đầu câu, không in hoa cả cụm.
- Nút là động từ nói đúng việc sẽ xảy ra: "Tạo phiên", "Lưu", "Xoá nhánh".
- Bỏ dòng phụ chỉ nhắc lại nhãn ("Chép" + "Chép toàn bộ nội dung vào bộ nhớ tạm" → chỉ "Chép").
- Bỏ chú thích tiếng Anh trong ngoặc khi tiếng Việt đã đủ nghĩa ("Cây làm việc sạch (Working
  tree clean)" → "Không có thay đổi").
- Dấu " · " nối tối đa hai thông tin ngắn. Nhiều hơn thì tách dòng hoặc bỏ bớt.
- Lỗi: nói chuyện gì hỏng và làm gì tiếp, không xin lỗi.
- Một việc giữ một tên trong suốt luồng ("Chép" thì thông báo là "Đã chép").
- Đơn vị bằng tiếng Việt: "5 phút", "2 ngày", "vừa xong". Một bộ định dạng duy nhất cho tiền
  ("$0.00", "<$0.01"), token (`formatTokenCount`: "12,3K") và thời lượng (`formatDuration`).
- Không dòng gỡ lỗi (chuỗi ISO, đường dẫn "Nguồn") trên bề mặt chính; để sau nút "Chi tiết".

**Bảng từ** (một việc một từ; chính tả "Huỷ", "Xoá", "Tuỳ"):

| Việc | Dùng | Không dùng |
|---|---|---|
| Làm lại sau khi tải/thao tác lỗi | Thử lại | Tải lại, Làm lại |
| Tải lại dữ liệu đang hiện (nút ↻, contentDescription) | Tải lại | Làm mới |
| Đảo ngược thao tác của chính người dùng vừa làm (ví dụ xoá khỏi hàng đợi) | Hoàn tác | Hoàn lại |
| Khôi phục tệp về trước một lần sửa của agent | Bỏ sửa này (xác nhận: "Xác nhận bỏ sửa") | Hoàn tác |
| Bỏ chỉnh sửa chưa lưu (tệp, biểu mẫu, Git) | Bỏ thay đổi | Hoàn tác, Huỷ bỏ |
| Nút thoát hộp xác nhận/biểu mẫu (Ghost) | Huỷ | Hủy, Thôi |
| Nút thoát hộp chỉ đọc (Ghost) | Đóng | OK, Xong |
| Chép vào bộ nhớ tạm, thông báo sau đó | Chép / Đã chép | Sao chép |

## 7. Icon

- Một độ dày nét: 1.8 cho icon 14–20dp.
- Chỉ-icon chỉ cho việc phổ biến (làm mới, đóng, chép, xoá, ⋮), luôn có `contentDescription`.
  Việc không phổ biến (thử MCP, đo hạn mức) phải có chữ.
- Thông báo = `Ic.BELL`. Icon chọn theo nghĩa, không dùng icon cảnh báo cho trạng thái an toàn.
- Lỗi (InlineNotice, EmptyState lỗi, dòng lỗi tải lên) = `Ic.ALERT`. `Ic.SHIELD_ALERT` chỉ cho
  quyền/rủi ro (chế độ bỏ qua quyền, root shell).

## 8. Chuyển động

- Chuyển cảnh thường 150–250ms; đổi màn ≤120ms hoặc tức thì (công cụ cho người dùng thạo, nên
  nghiêng về tức thì). Tôn trọng animator scale = 0.
- Cử chỉ ẩn (nhấn giữ, chạm lại mục đang chọn) luôn có nút nhìn thấy làm cùng việc.

Các điểm còn tranh luận: công tắc hay ô đánh dấu (ở đây: công tắc chỉ cho hiệu lực ngay); độ dày
đặc (giữ chế độ gọn, chỉ bớt khoảng đệm; sàn là 12sp và vùng chạm theo bảng ở §2).

## 9. Giới hạn khi sửa giao diện

- Chỉ đổi phần trình bày. Giữ nguyên trạng thái, callback, luồng dữ liệu, gọi mạng.
- Giữ nguyên chữ ký của mọi hàm không `private` (tên, tham số, kiểu), vì tệp khác đang gọi.
- Giữ cách bố cục thích ứng ngang/dọc sẵn có.
- Kiểm tra biên dịch: `~/Projects/turbo-tools/check.sh Ten1.kt Ten2.kt`.
