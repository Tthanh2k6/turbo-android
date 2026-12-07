# Audit C: base and settings

Files read in full: Ui.kt (754), DesignSystem.kt (539), AppTheme.kt (554), MainActivity.kt (2585; UI part
L216-787 plus the error and nav helpers L965-1002, L1231-1261, L2554-2565), UsageScreen.kt (1323),
SchedulesScreen.kt (1327), SettingsHubScreen.kt (424), SettingsScreen.kt (784), AgentsScreen.kt (568),
McpScreen.kt (664), SkillsScreen.kt (374), PluginsScreen.kt (463), DESIGN.md (207). I also read
V6Controls.kt L813-872 (AutoCompactSettingsCard) because it renders inside AgentsScreen.
Skills used: all 9 (checklists, debates and the sections that apply). The contrast numbers come from a
script that applies the WCAG formula to every palette in AppTheme.kt, after `ensureReadable`.

**Verdict.** The base is restrained and mostly coherent: grey chrome, one accent, flat rows, few AI-slop
signs. The serious problems are in the foundations, not the screens. (1) `OnAccent` picks the wrong
text colour, so labels on Primary buttons fail contrast in the default theme. (2) `ensureReadable` skips
status colours and textPrimary, so 14 of 24 theme variants have unreadable status text. (3) `AppSwitch`
and the clickable `AgentTagChip` missed the 44dp pass. (4) Form dialogs throw away what the user typed
or hide their errors behind the dialog. In the settings pages the earlier redesign stopped partway: five
pages are migrated, SchedulesScreen is not, and the shared pieces (notice, field label, token field)
were copied into each file instead of moved into Ui.kt.

## Contrast data behind C01 and C14 (after ensureReadable, WCAG 2)

- Primary label `OnAccent` on the accent colour: turbo dark and light 2.87, tokyo-night/dark 2.52,
  one-dark/dark 2.36, dracula/dark 2.41, gruvbox/dark 2.53, github/dark 2.85, everforest/light 2.90.
  For the custom swatches amber, blue, violet and cyan the ratio is 2.4-2.9. Black text on the same
  swatches gives 6.8-8.1.
- Status colour as text, minimum on bg or card: turbo/light amber 2.95 and green 3.44; rose-pine/light
  amber 2.05; everforest/light amber 2.12 and green 2.69; nord/dark red 2.46; solarized/dark red 2.81;
  catppuccin/light amber 2.31. 14 of 24 variants have at least one failure.
- textPrimary on elevatedSurface (Tonal button, selected row) in tokyo-night/light: 3.52.
- Accent against surfaces (non-text, 3:1): turbo/light 2.32, tokyo/light 2.41, everforest/light 2.42.
  This affects the on-switch track, the selected rail icon and progress bars.

## Findings

### Ui.kt
- C01 [P1] Ui.kt:100 | `OnAccent` switches to white only when accent luminance <= 0.42, so Primary labels and the send icon are 2.4-2.9:1 on the default amber and on 10 variants | type-color-craft/2.2 "black or white: (L1+L2)/2 > 0.179" | `if (accent.luminance() > 0.179f) Color(0xFF0B0C0E) else Color.White`, or pick the colour with the higher contrastRatio | S
- C02 [P1] Ui.kt:713 | AppDialog uses the default DialogProperties, so a stray tap outside closes form dialogs (MCP form, schedule form, plugin install) and the typed input is lost | ux-heuristics/13 "work safe from overlays"; ui-components/6 "no hidden click-anywhere close" | add `dismissOnOutside: Boolean = true` and pass it to `DialogProperties(dismissOnClickOutside = …)`; form dialogs pass false | S
- C03 [P2] Ui.kt:742 | the content slot does not scroll and has no max height; dialogs that do not add their own verticalScroll get clipped by the keyboard | layout-spacing-motion/3 layout stability | wrap `content()` in `Column(Modifier.weight(1f, false).verticalScroll(…))` and cap the dialog at `heightIn(max = 85% of screen)` | S
- C04 [P2] Ui.kt:171 | AppIconButton has no `contentDescription`, so every icon-only control (refresh, trash, edit, eye, ⋮) is announced as a bare "Button", with no tooltip | ux-writing-a11y/3.6 "icons need text"; ui-components/10 | add a `contentDescription: String` parameter and `semantics { contentDescription; role = Role.Button }`; show a TooltipBox on long-press | M
- C05 [P2] Ui.kt:140,222 | AppButton and ChoiceChip use bare `clickable` with no role or selected semantics, so chip selection exists only visually | ux-writing-a11y/3.5; ui-components/0 "custom must equal native" | AppButton `clickable(role = Role.Button)`; ChoiceChip `selectable(selected, role = Role.Tab)` | S
- C06 [P2] Ui.kt:633 | AppTextField has no `label`, `error`, `visualTransformation` or `prefix`. Screens build their own wells (SettingsTokenField, Usage port field) and three copies of a field label | ui-components/3 "visible label outside every field"; design-process/3 "promote a pattern on its second appearance" | add `label` (above the field, TextSecondary 14), `error` (DangerRed caption below plus a red border), `visualTransformation` and `prefix`; delete the private copies | M
- C07 [P2] Ui.kt:651,675 | no visible focus state (the border stays Hairline), and `enabled = false` looks the same as editable (MCP edit "Tên") | ux-writing-a11y/3.4 focus 3:1; ui-components/3 "read-only data as plain text" | accent border while focused (`collectIsFocusedAsState`); disabled: no well, TextSecondary text | S
- C08 [P2] Ui.kt:470 | in a SettingRow only the switch can be tapped, not the title | ui-components/2 "whole row clickable via label" | add `onClick: (() -> Unit)? = null` and make the row `toggleable`/`clickable` | S
- C09 [P2] Ui.kt (new) | seven notice variants: 5 identical private copies (Settings/Agents/Mcp/Skills/PluginsNotice), ScheduleNoticeRow and the Usage banner | design-process/3 governance "drift is the default"; ui-anti-slop/4 inconsistency | add `InlineNotice(text, kind = Error|Success|Info, onDismiss = null)` to Ui.kt; Error = surfaceCard(borderColor = DangerRed), Success = a single line with a check icon | S
- C10 [P2] Ui.kt (new) | there is no anchored menu primitive, so ⋮ opens a full AppDialog | ui-components/6 "popover for anchored content; modal only for blocking tasks" | add `AppMenu(expanded, onDismiss) { MenuRow… }` on DropdownMenu/Popup with PanelBg, Radius.md and a Hairline border | M
- C11 [P3] Ui.kt:318 | Badge draws status-coloured text on a 12% tint of the same colour, so it inherits the C14 failures and loses a little more contrast | type-color-craft/2.2 | use the text-safe status values from C14 | S
- C12 [P3] Ui.kt:51-66 | 7 names for 5 sizes (`micro` = `caption`, `label` = `body`); new code will pick `micro` assuming it is smaller | design-process/3 "each token a deliberate decision" | mark `micro` and `label` `@Deprecated(replaceWith = …)` | S
- C13 [P3] Ui.kt:228,233,273 | off-grid padding of 11dp and 7dp in ChoiceChip, PickerButton and ListRow | layout-spacing-motion/2 4dp scale | 12 and 8 | S

### AppTheme.kt
- C14 [P1] AppTheme.kt:198-210 | `ensureReadable` fixes only textSecondary and textMuted. Status colours used as text (Badge, "Lỗi kết nối", the MCP error line, the Danger button) fail in 14 variants; textPrimary fails on elevatedSurface in tokyo-night/light; codeSurface (placeholders) is not checked | type-color-craft/2.2 "check every real pair"; ux-writing-a11y/3.2 | also fix textPrimary; add codeSurface to `surfaces`; lerp statusGreen, statusAmber and dangerRed toward textPrimary until they reach 4.5 on bg and cardSurface; lerp accent until it reaches 3:1 on bg, panelBg and elevatedSurface | M
- C15 [P1] AppTheme.kt:305-310 | compact density multiplies `density` by 0.9, which shrinks sp as well: 12sp becomes 10.8 and 44dp targets become 39.6. Combined with font size 90% the smallest text is 9.7sp | type-color-craft/1.1 "nothing under 12px"; ux-writing-a11y/2.3 | compensate with `fontScale = base.fontScale * fontMul / densityMultiplier`; better, implement compact as a spacing CompositionLocal instead of changing Density | S
- C16 [P2] AppTheme.kt:384-391 | daemon health is shown only as a 7dp red or green dot on the logo | ux-writing-a11y/3.3 "colour never the only signal"; type-color-craft/2.8 | when not ok, add Ic.INFO in DangerRed plus a contentDescription ("Mất kết nối daemon") | S
- C17 [P2] AppTheme.kt:458 | a long press on the active rail item hides the whole rail, and tapping the active item again toggles the side panel (MainActivity:996). Both are hidden gestures | ui-components/0 "nothing essential hides behind long-press"; ux-heuristics/2 | keep the gestures, but add a visible `AppIconButton(Ic.SIDEBAR, "Ẩn thanh bên")` at the bottom of the rail | S
- C18 [P2] AppTheme.kt:515,524 | in the compact nav bar the items and the search button are 36dp | ux-writing-a11y/2.3 targets | 44dp | S
- C19 [P3] AppTheme.kt:59 | the "Theo theme" swatch is a fixed grey 9CA3AF, so the preview does not show the real colour | ux-heuristics/3 honesty | draw the current family's accent for id "theme" | S
- C20 [P3] AppTheme.kt:378,394 | the rail logo and search buttons are 40dp | targets | 44dp | S

### DesignSystem.kt
- C21 [P1] DesignSystem.kt:386-393 | AppSwitch has a 44x26dp hit area (missed in tonight's 44dp pass) and is used on every settings row | ui-components/1 "44x44"; ux-writing-a11y/2.3 | keep the visual track, but put the touch area on a 48dp-tall outer Box with `toggleable(checked, role = Role.Switch)` | S
- C22 [P1] DesignSystem.kt:414-419 | a clickable AgentTagChip is about 28dp tall and is the selector in the MCP form and the schedule form | targets; ui-components/2 | `heightIn(min = 40.dp)`, selectable/toggleable semantics, Ic.CHECK when selected | S
- C23 [P2] DesignSystem.kt:376-385 | off-state track (ElevatedSurface) is about 1.1:1 against the card in dark turbo, so off looks disabled | ui-components/2 "off can look disabled"; a11y/3.2 non-text 3:1 | off: transparent track with a 1.5dp TextMuted border and a TextMuted thumb | S
- C24 [P2] DesignSystem.kt:72-74,101 | agent colours are hard-coded for dark: emerald is 1.78:1 and blue 2.35:1 on the light background, so agent dots disappear in light themes | type-color-craft/2.4 "design dark, don't invert" | use a darker variant when `!palette.isDark` (059669, 2563EB, C2410C, 6B7280) | S
- C25 [P2] DesignSystem.kt:491 | TextPromptDialog does not autofocus and Enter does not submit | ui-components/3 "Enter submits"; ux-heuristics/8 keyboard | `ImeAction.Done` → onConfirm when canSave; FocusRequester when the dialog opens | S
- C26 [P3] DesignSystem.kt:512-516 | relative time shows "1m" for anything under 60 s, with English units m/h/d/mo | ux-writing-a11y/1.7 | "vừa xong", "5 phút", "3 giờ", "2 ngày", "4 tháng" | S
- C27 [P3] DesignSystem.kt:438 | ConfirmActionDialog defaults to a generic "Xoá" | ux-writing-a11y/1.2 | make `confirmLabel` required | S
- C28 [P3] DesignSystem.kt:350-356 | toolVisualFor uses the accent colour for categories (tap, swipe, app), which breaks DESIGN §2 | type-color-craft/2.5 "one accent, used rarely" | TextSecondary for neutral tools; status colours only for risky ones | S
- C29 [P3] DesignSystem.kt:254 | IconTile still has dead parameters (boxSize, radius, alpha) | design-process/3 governance | @Deprecated → LineIcon | S
- C30 [P3] DesignSystem.kt:154,268,383 | icon stroke at similar sizes varies 1.5/1.7/1.8/1.9/2.0/2.2 | brand-logo-icon-craft/5 "one stroke, one grid" | 1.8 for 14-20dp, 1.5 for 24dp and up; show selection by colour, not stroke | S

### MainActivity.kt (UI parts)
- C31 [P1] MainActivity.kt:1256-1258 | when a quick git pull/push/fetch fails, the app switches to the Git screen but appends the error to the chat timeline, so the user sees nothing | ux-heuristics/3 "every action answers"; ui-components/11 | add an app-level notice/snackbar slot in the root Box; non-chat errors go there | M
- C32 [P2] MainActivity.kt:2554 | errors from project and session actions (pin, remove project, rename) also go into the open chat even when the action came from another screen | same | use the same slot as C31 for errors not tied to the open session | S
- C33 [P2] MainActivity.kt:382 | the 300ms Crossfade between whole screens composes two heavy screens at once and discards their `remember` state (unsaved URL or token, MCP filter, Usage scroll) | layout-spacing-motion/5 "150-250ms routine"; ux-heuristics/13 | `rememberSaveableStateHolder().SaveableStateProvider(screen)`; `tween(120)` or no transition | M
- C34 [P2] MainActivity.kt:999-1000 | navigating to a screen always reopens its side panel, overriding both the saved choice and the default (Usage defaults to collapsed) | ux-heuristics/6 "remember previous selections" | do not call `setSidePanelCollapsed(false)` when navigating | S

### SettingsHubScreen.kt
- C35 [P2] SettingsHubScreen.kt:109-126 | once the hub sidebar is collapsed, no detail page has a button to bring it back; the only ways are tapping the rail again or Ctrl+B | ux-heuristics/2 discoverability | while collapsed, render a 44dp column with `AppIconButton(Ic.SIDEBAR)` left of the detail pane (keeps the change inside this file) | S
- C36 [P2] SettingsHubScreen.kt:257-260 | the "Kết nối" status is a red or green dot only | ux-writing-a11y/3.3 | when not ok: `Badge("Mất kết nối", DangerRed)`; when ok: nothing | S
- C37 [P3] SettingsHubScreen.kt:49,52 | "Thông báo" uses Ic.PHONE although Ic.BELL exists; "Giao diện" uses SLIDERS, which reads as filters | ui-components/10 conventions | Ic.BELL; a palette glyph for Giao diện | S
- C38 [P3] SettingsHubScreen.kt:58,283 | only 3 of 12 rows have subtitles, so 44dp and 56dp rows are mixed in one list | layout-spacing-motion/1 rhythm | remove the 3 subtitles | S
- C39 [P3] SettingsHubScreen.kt:227-233 | the panel title uses title size with no lineHeight; DESIGN §5 says body SemiBold | DESIGN §5 | body, SemiBold, lineHeight 20 | S

### SettingsScreen.kt
- C40 [P1] SettingsScreen.kt:116-148,199 | switches and chips flip optimistically and never roll back on failure; the error appears at the top of a long page while the user is at the bottom | ui-components/2 "a switch that flips before the request finishes lies; settle or roll back visibly" | keep the previous settings; on failure call `onUpdateDaemonSettings(previous)` and show InlineNotice inside the changed section | S
- C41 [P2] SettingsScreen.kt:455 | "Đã lưu cấu hình kết nối" appears before the health check returns, so a wrong token shows success and an error together | ux-writing-a11y/1.4 "success must not overstate" | say nothing until the check returns, then "Đã kết nối · v…" or the error | S
- C42 [P2] SettingsScreen.kt:468-470 | "v0.3.0" is hard-coded, the daemon falls back to "v0.3.0" when unknown, and the environment line is fixed text | ux-heuristics/3 "missing data is Unavailable, not invented" | `BuildConfig.VERSION_NAME`; "Không rõ" when no health data; drop the environment line | S
- C43 [P2] SettingsScreen.kt:324-336 | the browser bridge switch is active but does nothing | ui-components/1 "disabled says why"; ux-heuristics/10 trust | `enabled = false`, keep the "Sắp có" Badge, hint "Cầu nối đang làm" | S
- C44 [P2] SettingsScreen.kt:242-253,597-611 | AccentDot targets are 36dp with no TalkBack name, and selection is shown only by the ring; 7 dots in a SettingRow overflow below about 600dp | targets; ux-writing-a11y/3.3, 3.6 | 44dp, `semantics { contentDescription = swatch.label; selected }`, put them in SettingsAdaptiveRow | S
- C45 [P2] SettingsScreen.kt:257 | font size options 90% and 95% bring 12sp text below 12 | type-color-craft/1.1 | options 100/110/120/130; coerce stored values to 100 or more | S
- C46 [P2] SettingsScreen.kt:625-678 | hand-built token field: 40dp tall, 32dp eye button, and the icon does not change (only the tint does) | ui-components/3 "text 'Show password' toggle"; targets | AppTextField(visualTransformation) with trailing `AppButton("Hiện"/"Ẩn", Ghost, compact)` (after C06) | S
- C47 [P2] SettingsScreen.kt:523-551,613-622 | private SettingsNotice and SettingsFieldLabel copies | C06, C09 | use InlineNotice and the `label` parameter | S
- C48 [P3] SettingsScreen.kt:170-184 | the "Hiện tất cả / Chỉ mục này" toggle duplicates the hub sidebar, and `onShowAllSections` is never wired | ux-heuristics/6 | remove the action and the "all" mode | S
- C49 [P3] SettingsScreen.kt:88-95 | settings reload on open with no indicator, so chips can jump | ux-heuristics/3 freshness | spinner in the top bar while fetching | S
- C50 [P3] SettingsScreen.kt:726-728 | theme grid gaps are 2dp and 4dp | layout 4dp scale | 8dp | S

### AgentsScreen.kt
- C51 [P1] AgentsScreen.kt:136-169 | the auto-compact switch and slider are optimistic with no rollback; the error appears above the four cards | ui-components/2 (as C40) | roll back on failure; put the notice right after the auto-compact card | S
- C52 [P2] AgentsScreen.kt:222 | while loading or with the daemon down, `defaultAgentDetails` render as real data: every agent shows "Chưa cài" with a Primary "Cài đặt" | ui-components/11 "no mock data; never empty before load"; ux-heuristics/3 | `loading && agents.isEmpty()` → "Đang tải agent…" rows; on failure, an error state with "Thử lại" | S
- C53 [P2] AgentsScreen.kt:413-515 | three controls set the same default model (picker sheet, model chip row, text field with Lưu), plus effort chips: about 12 controls per card | ux-heuristics/8 "show less when overwhelming"; ui-anti-slop/4 "everything same weight" | keep the PickerButton (the sheet already has effort and refresh); move "ID model khác" into the sheet; remove the chip row | M
- C54 [P2] AgentsScreen.kt:543-548 | the "Đăng nhập" button shows for agents that are not installed | ui-components/1 "hide what can never be used" | show it only when installed | S
- C55 [P2] AgentsScreen.kt:203-210 | notices stack at the top and are never cleared | ui-components/11 | InlineNotice(onDismiss); clear on the next action | S
- C56 [P3] AgentsScreen.kt:528-565 | each card has a Primary button, so 4 Primaries are on screen | DESIGN §4.10; ui-components/1 "one primary per view" | Tonal on each card; Primary only for "Cài đặt" | S
- C57 [P3] AgentsScreen.kt:399 | "npm: agy update" shows a command as if it were a package, and "ID: claude" repeats the name | ux-writing-a11y/1.6 | show `npm:` only for npm agents; drop the ID | S
- C58 [P3] AgentsScreen.kt:182 (also Mcp:146, Skills:153, Plugins:160, Schedules:220, Usage:191) | the 40dp refresh spinner box replaces a 44dp button, so the Primary next to it shifts 4dp | layout-spacing-motion/3 stability | `Box(Modifier.size(44.dp))`; each batch fixes its own files | S
- C59 [P3] AgentsScreen.kt:212-218 | a comment says the auto-compact block is not boxed, but AutoCompactSettingsCard (V6Controls) is a card as heavy as the agent cards, and neither group has a heading | layout-spacing-motion/1 hierarchy | add `SectionHeader("Tự thu gọn ngữ cảnh")` and `SectionHeader("Agent")` (removing the card belongs to the V6Controls owner) | S

### McpScreen.kt
- C60 [P1] McpScreen.kt:214-216,252-254 | `onSave` closes the dialog before the request; on failure the whole form (name, command, args, env) is lost and the error shows behind it | ui-components/3 "keep input after failure"; ux-heuristics/13 | keep the dialog open with `loading` on Lưu; close on success; show the error inside the dialog | S
- C61 [P1] McpScreen.kt:510 | the 8-field form closes on a tap outside (C02) | ux-heuristics/13 | `dismissOnOutside = false` | S
- C62 [P2] McpScreen.kt:367-377 | Test (Ic.PLAY, which reads as "start"), Edit and Trash are icon-only, 36dp, and Trash sits next to Edit | ui-components/10 "non-universal icons labelled"; ui-components/1 "destructive separated" | `AppButton("Thử", Ghost, compact)`; move Sửa and Xoá into a ⋮ AppMenu (C10) | S
- C63 [P2] McpScreen.kt:631-652 | multi-select uses AgentTagChip: small, does not look like a checkbox, and silently refuses to deselect the last agent | ui-components/2 "checkboxes for multiple"; ux-heuristics/3 | ChoiceChip(dot) with Ic.CHECK; hint "Chọn ít nhất một agent" | S
- C64 [P2] McpScreen.kt:656-661 | "Bật máy chủ này" is a switch inside a form that applies only on save | ui-components/2 "switch only for immediate effect; checkbox on submit" | AppCheckbox (new in Ui.kt) or two ChoiceChips | S
- C65 [P2] McpScreen.kt:556-565 | in edit mode the disabled name field still looks editable | ui-components/3 "read-only as plain text" | show the name as plain mono text when editing | S
- C66 [P3] McpScreen.kt:435-445 | all tool names are joined into one unbounded paragraph | ux-writing-a11y/1.4 "counts after about three items" | first 8, then "+N công cụ" to expand | S
- C67 [P3] McpScreen.kt:183-191 | the empty state has no action | ui-components/11 "every empty state offers an action" | `action = AppButton("Thêm máy chủ", Tonal)` | S

### SkillsScreen.kt
- C68 [P2] SkillsScreen.kt:219-227 | when loading fails, the red error and "Cài skill đầu tiên từ Git" show together | ui-components/11 "separate error from empty"; ux-heuristics/3 | require `errorNotice == null` for the empty state (as MCP does); error state with "Thử lại" | S
- C69 [P2] SkillsScreen.kt:250-252 | the install dialog closes before the request; on failure the URL is lost | ui-components/3 | keep the dialog open while installing; show the error inside | S
- C70 [P2] SkillsScreen.kt:358-371 | tapping the description expands it, but nothing shows it can be tapped | ui-components/0 "interactive looks interactive" | when text overflows, show "Xem thêm" / "Thu gọn" (Ghost, compact) using `hasVisualOverflow` | S
- C71 [P2] SkillsScreen.kt:349-354 | a 36dp trash button sits right next to the switch | targets; destructive separated | 44dp and 16dp spacing, or a ⋮ menu | S
- C72 [P3] SkillsScreen.kt:197 | the "Turbo" filter is unclear | ux-writing-a11y/1.6 | "Turbo Android", with counts per filter | S

### PluginsScreen.kt
- C73 [P2] PluginsScreen.kt:222-230 | the error and "Cài plugin đầu tiên" show together on failure | as C68 | as C68 | S
- C74 [P2] PluginsScreen.kt:98-99 | the dialog closes before the install request; on failure the spec is lost | as C69 | as C69 | S
- C75 [P2] PluginsScreen.kt:362 | 36dp trash, which is the only control on marketplace rows | targets | 44dp | S
- C76 [P3] PluginsScreen.kt:372-379 | descriptions are unbounded here but clamped to 2 lines in Skills | consistency | the same 2-line clamp with "Xem thêm" | S

### SchedulesScreen.kt
- C77 [P1] SchedulesScreen.kt:876,880,937 | form validation and save errors go to the parent `errorNotice`, which renders behind the open dialog, so pressing "Tạo lịch" looks like it does nothing | ux-heuristics/3 "a click that does nothing"; ui-components/3 "errors next to the field" | local `formError` shown inside the dialog under the cron or date field | S
- C78 [P1] SchedulesScreen.kt:942 | the schedule form (with a long prompt) closes on a tap outside | C02 | `dismissOnOutside = false` | S
- C79 [P2] SchedulesScreen.kt:324-347,449-453 | old style: one card per schedule, 16dp list padding, no 760dp cap (cards about 1100dp wide in landscape) | DESIGN §4.2, §5 settings template; ui-anti-slop/4 inconsistency | flat rows with HDivider, `widthIn(max = 760.dp)`, 24dp padding | M
- C80 [P2] SchedulesScreen.kt:212-216 | only this page has a leading Back button (to Chat); its hub siblings have none | consistency | remove it (C35 covers the sidebar) | S
- C81 [P2] SchedulesScreen.kt:282-298,392-426 | notice rows with a "Đóng" button that no other settings page uses | C09 | InlineNotice | S
- C82 [P2] SchedulesScreen.kt:520-525 | the ⋮ button is 32dp | targets | 44dp | S
- C83 [P2] SchedulesScreen.kt:971-1000 | presets are actions but render as ChoiceChips with a derived "selected" ("Sau 1 giờ" is never selected; "Khi hạn mức đặt lại" = gate on) | ui-components/1 vs /2 (action vs selection) | `AppButton(Ghost, compact, icon)`; the result shows in the fields below | S
- C84 [P2] SchedulesScreen.kt:1150-1165 | "Phiên có sẵn" offers only the first 15 sessions as horizontally scrolling chips; with no sessions the chip stays selected but the new-session fields appear | ui-components/4 pickers; ux-heuristics/3 | a PickerButton that opens a searchable session list; disable the chip when there are no sessions | M
- C85 [P2] SchedulesScreen.kt:1174-1186,1237-1243 | AgentTagChip used as a single-select: 28dp, and selection shown only by dot colour | C22 | `ChoiceChip(dot = tint)` | S
- C86 [P2] SchedulesScreen.kt:1219-1228 | a switch inside a form that applies only on save | C64 | checkbox | S
- C87 [P3] SchedulesScreen.kt:652-686 | ⋮ opens a full AppDialog used as a menu | ui-components/6 | anchored AppMenu (C10) | S
- C88 [P3] SchedulesScreen.kt:1093-1111 | a debug line "Gửi lên daemon <ISO>" in micro text | ui-anti-slop/3 "no template leakage" | remove it; show "Chạy lúc 02:00, thứ Bảy 06/12" | S
- C89 [P3] SchedulesScreen.kt:1302 | an unknown cron expression is described as "phút=…, giờ=…" | ux-writing-a11y/1.6 | "Lịch cron tuỳ chỉnh" | S
- C90 [P3] SchedulesScreen.kt:243-280,309-320 | the preset strip duplicates the dialog presets, and the EmptyState Primary duplicates the top-bar Primary | ui-components/1 "two buttons with the same effect" | remove the strip; make the EmptyState action Tonal | S

### UsageScreen.kt
- C91 [P2] UsageScreen.kt:244-256 | the side panel "Mục" lists ListRows without onClick; they look like navigation but do nothing | ui-components/0 "static does not look interactive" | make each row scroll to its section (BringIntoViewRequester), or remove the panel | M
- C92 [P2] UsageScreen.kt:135-143,1052-1105 | while loading or after a failed fetch, 5 fallback cards with "—" render as if they were real data | ui-components/11 "no mock data"; ux-heuristics/3 "keep last good data marked stale" | loading: cards with placeholders; failure: keep the old data labelled "Dữ liệu lúc HH:mm", or an error state with "Thử lại" | M
- C93 [P2] UsageScreen.kt:574,1183,1287 | costs use $%.4f on cards, $%.2f or $%.4f for the session, and $%.3f per turn | type-color-craft/1.11 numbers | one `formatUsd()`: "$0.00", and "<$0.01" for tiny amounts | S
- C94 [P2] UsageScreen.kt:916,1120,956,1112 | two token formatters (K vs k); uptime "2d 3h 4m" in English; `String.format("%.1f s")` with no Locale (so a comma in Vietnamese) | type-color-craft/1.11; ux-writing-a11y/1.7 | one formatter with Locale.US for decimals; Vietnamese units ("2 ngày 3 giờ", "45 giây") | S
- C95 [P2] UsageScreen.kt:848-890 | a hand-built port field (BasicTextField plus prefix text) | C06 | `AppTextField(prefix = "http://127.0.0.1:")` | S
- C96 [P3] UsageScreen.kt:272-299 | its own error banner (0.45-alpha border, "Đóng") | C09 | InlineNotice | S
- C97 [P3] UsageScreen.kt:503-523,621,766 | "Nguồn <path>" appears on every card | ui-anti-slop/3 leakage; ux-writing-a11y/1.4 "layer detail" | put it behind an Ic.INFO tap | S
- C98 [P3] UsageScreen.kt:817-840 | the port row is clickable and its Tonal "Xem trước" button does the same thing | ui-components/1 "two buttons with the same effect" | keep the row tap and the external-link icon; remove the Tonal button | S
- C99 [P3] UsageScreen.kt:173-216 | top bar = 3 chips, 2 icons and a Tonal "Đo hạn mức Claude", which crowds portrait when the panel is open | layout-spacing-motion/3 responsive | move "Đo hạn mức Claude" to the Claude card header (Ghost, compact) | S

### DESIGN.md
- C100 [P1] DESIGN.md:27-39 | the TextSize table still says 11/12/13/14/15/17/22 while the code uses 12/14/16/18/24; agents that follow DESIGN.md will size text wrong | design-process/3 "one source of truth" | rewrite it (proposal 1 below) | S
- C101 [P1] DESIGN.md:63 | "tap target 40dp (dense: 36dp)" contradicts the 44dp primitives | same | proposal 2 | S
- C102 [P2] DESIGN.md:165-168 | ⋮ menus are specified as an AppDialog | ui-components/6 | anchored AppMenu (proposal 9) | S
- C103 [P2] DESIGN.md (missing) | no rules for loading, error or stale states, optimistic updates, form labels and errors, dialog dismissal, notices, accessible names, or colour-only status | see sources below | proposals 3-14 | M

## Which settings files still use the old style

| File | Status |
|---|---|
| SettingsHubScreen.kt | Migrated (ListRow, SectionHeader, ChoiceChip). Missing: a way back when the sidebar is collapsed (C35), colour-only status dot (C36). |
| SettingsScreen.kt | Migrated (SettingRow, adaptive rows, 760dp). Leftovers: private notice, label and token field (C46, C47), the "Hiện tất cả" mode (C48). |
| AgentsScreen.kt | Mostly migrated (one card per agent is allowed). Too many controls per card (C53); 4 Primaries (C56); auto-compact card is equal-weight with no header (C59). |
| McpScreen.kt, SkillsScreen.kt, PluginsScreen.kt | Migrated (flat rows + HDivider, 760dp, top bar with a single Primary). Leftovers: 5 copies of the notice and 2 copies of the form label (C09); 36dp icon buttons; AgentTagChip used as a control. |
| **SchedulesScreen.kt** | **Still old style**: cards per item, 16dp padding, no 760dp cap, its own Back button, "Đóng" notice rows, a menu built from AppDialog, a preset strip, AgentTagChip used as a selector, actions styled as ChoiceChips (C79-C90). |
| GitHubScreen.kt (group B, inside the hub) | Looks migrated (760dp, ScreenTopBar); not audited here. |
| V6Controls.kt (group A; AutoCompactSettingsCard, SafetyPermissionModesSection) | Shown inside Agents and Settings; AutoCompact is still a card (C59). |

So the shared pieces were never moved into Ui.kt: notice, field label, password/prefix field, anchored
menu, checkbox, and a 44dp spinner placeholder. That is why the 5 migrated pages still drift.

## Proposed DESIGN.md updates (justified by the new skills)

Write these into DESIGN.md in Vietnamese; the wording below is ready to paste.

1. **§2 Cỡ chữ** (C100): table `micro`/`caption` 12, `label`/`body` 14, `reading` 16, `title` 18,
   `display` 24 (micro and label are aliases that will be removed). Minimum lineHeight: 12→16, 14→19,
   16→22, 18→23, 24→30. Do not render text below 12sp under any setting (font scale or compact mode).
   (type-color-craft/1.1)
2. **§2 Khoảng cách / vùng chạm** (C101): minimum hit area 44dp. 36dp is allowed only for secondary
   icon buttons inside dense rows, with at least 8dp to the next control. Switches and checkboxes:
   the whole row is clickable. Compact mode reduces padding, not text or hit areas.
   (ux-writing-a11y/2.3; ui-components/1)
3. **§2 Màu, add rules**: (a) `OnAccent` = black if the accent's luminance > 0.179, otherwise white.
   (b) Every text/background pair, including status colours used as text and text on CodeSurface,
   must reach 4.5:1 in all 24 variants; `ensureReadable` enforces it, and nobody hard-codes their
   own colour. (c) Accent and switch tracks need 3:1 against the surface. (d) Agent colours have a
   light-theme variant. (type-color-craft/2.2, 2.4; ux-writing-a11y/3.2)
4. **§2 Màu, "không chỉ bằng màu"**: StatusDot never stands alone for an error state. Pair it with a
   Badge or an icon and an accessible name. A healthy state can show nothing. (ux-writing-a11y/3.3)
5. **§2 Màu nhấn**: add "viền ô nhập đang focus" to the list of allowed accent uses.
   (type-color-craft/2.5 "accent owns … focus rings")
6. **§3 Thành phần, add**: `InlineNotice`, `AppMenu`, `AppCheckbox`, `AppTextField(label, error,
   visualTransformation, prefix)`, `AppIconButton(contentDescription)`, `SettingRow(onClick)`,
   `AppDialog(dismissOnOutside)`. Rule: "if a pattern appears in a second file, move it into Ui.kt;
   do not copy it as `private`". (design-process/3)
7. **New §, "Trạng thái"**: every screen that loads data has four distinct states: loading (spinner
   in a 44dp box in the top bar, or placeholder rows), empty (EmptyState with an action), load error
   (message + "Thử lại", never shown together with the empty state), stale (keep the old data with
   "Dữ liệu lúc HH:mm"). Never show fake or default data as if it were real.
   (ui-components/11; ux-heuristics/3)
8. **New §, "Phản hồi sau thao tác"**: switches and chips that call the network may update first, but
   must roll back visibly on failure. Put the notice next to what changed; an error from screen X
   never goes into the chat timeline. Do not report success before the server confirms.
   (ui-components/2 "a switch that flips first lies"; ux-writing-a11y/1.4)
9. **§5 Hộp thoại và menu** (C102): ⋮ opens an `AppMenu` anchored to the button; AppDialog is only for
   confirmations and forms. Form dialogs: `dismissOnOutside = false`, keep the dialog open while
   saving (Primary with loading), show errors inside the dialog under the field, Enter submits, focus
   the first field. Forms with more than about 6 fields become a page. (ui-components/6, /3)
10. **New §, "Biểu mẫu"**: a visible label above every field; the placeholder is only an example
    ("npx", "0 2 * * *"); read-only data as plain text, not a disabled field. A switch only for an
    immediate effect; in a form that applies on Save, use a checkbox. Multi-select = chips with a
    check mark, never a coloured dot alone. (ui-components/2, /3; ux-writing-a11y/1.3)
11. **§6 Câu chữ, add**: units in Vietnamese ("5 phút", "2 ngày", "vừa xong"); one formatter for money
    ("$0.00", "<$0.01"), for tokens ("12,3K" style, one form only) and for durations; no debug lines
    (ISO strings, "Nguồn" paths) on the main surface; put them behind a "Chi tiết" control.
    (type-color-craft/1.11; ux-writing-a11y/1.7; ui-anti-slop/3)
12. **New §, "Icon"**: one stroke weight (1.8 for 14-20dp); icon-only only for common actions
    (refresh, close, copy, delete, ⋮), with a contentDescription; non-universal actions (MCP test,
    measure quota) need text. Notifications = BELL. (ui-components/10; brand-logo-icon-craft/5)
13. **New §, "Chuyển động"**: routine transitions 150-250ms, screen switches ≤120ms or none; hidden
    gestures (long press, tapping the active item again) must have a visible button with the same
    effect. Respect animator scale = 0. (layout-spacing-motion/5, checklist; ui-components/0)
14. **§5 Mẫu trang cài đặt**: ScreenTopBar (with Ic.SIDEBAR when the hub sidebar is collapsed), 24dp
    padding, `widthIn(max = 760.dp)`; a list of objects (MCP, skill, plugin, schedule) = flat rows +
    HDivider; at most one Primary in the top bar; refresh in a fixed 44dp box. Name SchedulesScreen as
    the page still to migrate. (layout-spacing-motion/3; ui-anti-slop/4 consistency)

Debates to note in DESIGN.md: switch vs checkbox (split; this proposal keeps switches only for
immediate effect); density (expert users favour dense layouts, so keep compact mode, but the floor
is 12sp and 40-44dp); 300ms crossfade vs instant (an expert tool should lean instant).

## Summary

**Counts:** P1 = 15, P2 = 56, P3 = 32 (total 103).

**Top 8**
1. C01 Ui.kt:100: OnAccent puts white on bright accents, so Primary labels are 2.4-2.9:1 in the
   default theme and 10 variants. One-line fix.
2. C14 AppTheme.kt:198: ensureReadable skips status colours and textPrimary, so 14/24 variants have
   unreadable status text (down to 2.05).
3. C21 DesignSystem.kt:386: AppSwitch hit area is 26dp tall (C22 AgentTagChip is 28dp).
4. C77 SchedulesScreen.kt:876: validation and save errors render behind the dialog, so "Tạo lịch"
   looks dead.
5. C60 + C02 McpScreen.kt:214 / Ui.kt:713: form dialogs close before saving or on a stray outside
   tap, and the typed input is lost.
6. C40 SettingsScreen.kt:116: optimistic switches never roll back; the error is off-screen.
7. C31 MainActivity.kt:1256: quick Git action errors go into the chat timeline; the Git screen shows
   nothing.
8. C100 DESIGN.md:27: the text-scale and tap-target tables are out of date, so every later fix
   session will be misled.

**Fix batches (no two batches share a file; run B1a and B1b first, in parallel)**

| Batch | Files | Findings | Size |
|---|---|---|---|
| B1a Foundation: primitives + docs | Ui.kt, DESIGN.md | C01-C13, C100-C103 (17) | M |
| B1b Foundation: theme + base controls | AppTheme.kt, DesignSystem.kt | C14-C30 (17) | M |
| B2 Shell + settings | MainActivity.kt, SettingsHubScreen.kt, SettingsScreen.kt | C31-C50 (20) | M |
| B3 Agents + MCP | AgentsScreen.kt, McpScreen.kt | C51-C67 (17), C58 for these files | M |
| B4 Lists + stats | SkillsScreen.kt, PluginsScreen.kt, UsageScreen.kt | C68-C76, C91-C99 (18), C58 for these files | M |
| B5 Schedules migration | SchedulesScreen.kt | C77-C90 (14), C58 for this file | L |

B2-B5 depend on the new Ui.kt APIs from B1a (InlineNotice, AppMenu, AppCheckbox, AppTextField
label/error/visualTransformation/prefix, `dismissOnOutside`, `contentDescription`). If B1a has not
landed, B2-B5 should do only the items that need no new API.
