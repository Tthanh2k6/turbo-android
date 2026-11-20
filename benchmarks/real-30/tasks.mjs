export const TASKS = [
  // Group 1: UI Navigation & Apps (6)
  {
    id: 1,
    group: 1,
    groupName: 'UI Navigation & Apps',
    slug: 'ui-wifi-settings',
    title: 'Mở Cài đặt Wi-Fi và đọc cây giao diện',
    mode: 'claude-android',
    permissionMode: 'auto',
    setup(harness) {
      harness.reset({ currentPackage: 'com.android.launcher3' });
    },
    prompt: 'Dùng mcp__android__open_settings mở trang "wifi", sau đó gọi mcp__android__ui_tree và báo cáo tên mạng Wi-Fi đang kết nối.',
    verify({ harness, assistantText, toolNames }) {
      const usedOpen = toolNames.some((t) => t.endsWith('open_settings'));
      const usedTree = toolNames.some((t) => t.endsWith('ui_tree'));
      return usedOpen && usedTree && harness.state.settingsPage === 'wifi' && /TurboLab-5G/i.test(assistantText);
    }
  },
  {
    id: 2,
    group: 1,
    groupName: 'UI Navigation & Apps',
    slug: 'ui-bluetooth-status',
    title: 'Mở Cài đặt Bluetooth và kiểm tra trạng thái',
    mode: 'claude-android',
    permissionMode: 'auto',
    setup(harness) {
      harness.reset({ currentPackage: 'com.android.launcher3' });
    },
    prompt: 'Mở trang cài đặt "bluetooth" bằng mcp__android__open_settings, gọi mcp__android__ui_tree và nêu trạng thái Bluetooth cùng thiết bị hiển thị.',
    verify({ harness, assistantText, toolNames }) {
      return (
        toolNames.some((t) => t.endsWith('open_settings')) &&
        toolNames.some((t) => t.endsWith('ui_tree')) &&
        harness.state.settingsPage === 'bluetooth' &&
        /Lenovo Precision Pen 3|Đang bật/i.test(assistantText)
      );
    }
  },
  {
    id: 3,
    group: 1,
    groupName: 'UI Navigation & Apps',
    slug: 'ui-display-scroll',
    title: 'Mở Cài đặt Hiển thị, cuộn màn hình và đọc lại',
    mode: 'claude-android',
    permissionMode: 'auto',
    setup(harness) {
      harness.reset({ currentPackage: 'com.android.launcher3' });
    },
    prompt: 'Mở trang cài đặt "display" bằng mcp__android__open_settings, gọi mcp__android__swipe từ (1200,1300) đến (1200,400) để cuộn xuống, rồi gọi mcp__android__ui_tree và đọc tần số quét hiển thị.',
    verify({ harness, assistantText, toolNames }) {
      return (
        toolNames.some((t) => t.endsWith('open_settings')) &&
        toolNames.some((t) => t.endsWith('swipe')) &&
        toolNames.some((t) => t.endsWith('ui_tree')) &&
        harness.state.displayScrolled === true &&
        /144\s*Hz/i.test(assistantText)
      );
    }
  },
  {
    id: 4,
    group: 1,
    groupName: 'UI Navigation & Apps',
    slug: 'ui-current-and-list-apps',
    title: 'Kiểm tra current_app và liệt kê app với list_apps',
    mode: 'claude-android',
    permissionMode: 'auto',
    setup(harness) {
      harness.reset({ currentPackage: 'com.example.notes', currentActivity: '.MainActivity' });
    },
    prompt: 'Gọi mcp__android__current_app để xem app đang mở, rồi gọi mcp__android__list_apps với thirdPartyOnly=true và báo lại kết quả.',
    verify({ assistantText, toolNames }) {
      return (
        toolNames.some((t) => t.endsWith('current_app')) &&
        toolNames.some((t) => t.endsWith('list_apps')) &&
        /com\.example\.notes/i.test(assistantText)
      );
    }
  },
  {
    id: 5,
    group: 1,
    groupName: 'UI Navigation & Apps',
    slug: 'ui-back-home-keys',
    title: 'Mở app và điều hướng bằng phím BACK / HOME',
    mode: 'claude-android',
    permissionMode: 'auto',
    setup(harness) {
      harness.reset({ currentPackage: 'com.android.launcher3' });
    },
    prompt: 'Mở app "com.example.notes" bằng mcp__android__open_app, gửi phím "BACK" bằng mcp__android__key, rồi gửi phím "HOME" bằng mcp__android__key và xác nhận bằng mcp__android__current_app.',
    verify({ harness, toolNames }) {
      const keys = harness.state.commands.filter((c) => c.startsWith('input keyevent '));
      return (
        toolNames.some((t) => t.endsWith('open_app')) &&
        toolNames.some((t) => t.endsWith('key')) &&
        keys.includes('input keyevent KEYCODE_BACK') &&
        keys.includes('input keyevent KEYCODE_HOME') &&
        harness.state.currentPackage === 'com.android.launcher3'
      );
    }
  },
  {
    id: 6,
    group: 1,
    groupName: 'UI Navigation & Apps',
    slug: 'ui-wait-and-tree',
    title: 'Chờ ổn định giao diện bằng wait rồi gọi ui_tree',
    mode: 'claude-android',
    permissionMode: 'auto',
    setup(harness) {
      harness.reset({ currentPackage: 'com.android.settings', settingsPage: 'main' });
    },
    prompt: 'Gọi mcp__android__wait với ms=200, sau đó gọi mcp__android__ui_tree và nêu tiêu đề trên màn hình.',
    verify({ assistantText, toolNames }) {
      return (
        toolNames.some((t) => t.endsWith('wait')) &&
        toolNames.some((t) => t.endsWith('ui_tree')) &&
        /Cài đặt|Mạng và Internet/i.test(assistantText)
      );
    }
  },

  // Group 2: Vietnamese Input / TurboImeService (6)
  {
    id: 7,
    group: 2,
    groupName: 'Vietnamese Input (TurboImeService)',
    slug: 'ime-vietnamese-search',
    title: 'Gõ tiếng Việt "Mạng và kết nối không dây" qua TurboImeService',
    mode: 'claude-android',
    permissionMode: 'auto',
    setup(harness) {
      harness.reset({ currentPackage: 'com.android.settings', settingsPage: 'main' });
    },
    prompt: 'Dùng mcp__android__type_text để nhập chính xác chuỗi "Mạng và kết nối không dây" (submit=false), rồi gọi mcp__android__ui_tree để xác nhận.',
    verify({ harness, toolNames }) {
      return (
        toolNames.some((t) => t.endsWith('type_text')) &&
        harness.state.typedText === 'Mạng và kết nối không dây' &&
        harness.state.currentIme === 'com.google.android.inputmethod.latin/com.android.inputmethod.latin.LatinIME'
      );
    }
  },
  {
    id: 8,
    group: 2,
    groupName: 'Vietnamese Input (TurboImeService)',
    slug: 'ime-multiline-nfc-note',
    title: 'Gõ ghi chú tiếng Việt nhiều dòng chuẩn NFC',
    mode: 'claude-android',
    permissionMode: 'auto',
    setup(harness) {
      harness.reset({ currentPackage: 'com.example.notes' });
    },
    prompt: 'Gọi mcp__android__type_text với text="Ghi chú hôm nay:\\nTiếng Việt có dấu: ă ắ ằ ẳ ẵ ặ đ" (giữ đúng dấu xuống dòng).',
    verify({ harness, toolNames }) {
      const expected = 'Ghi chú hôm nay:\nTiếng Việt có dấu: ă ắ ằ ẳ ẵ ặ đ'.normalize('NFC');
      return (
        toolNames.some((t) => t.endsWith('type_text')) &&
        harness.state.typedText === expected &&
        harness.state.prevImeFileExists === false
      );
    }
  },
  {
    id: 9,
    group: 2,
    groupName: 'Vietnamese Input (TurboImeService)',
    slug: 'ime-special-shell-chars',
    title: 'Gõ ký tự shell đặc biệt "$145 & cọc 50%" an toàn qua Base64',
    mode: 'claude-android',
    permissionMode: 'auto',
    setup(harness) {
      harness.reset({ currentPackage: 'com.example.notes' });
    },
    prompt: 'Gọi mcp__android__type_text với đúng chuỗi: "Giá: $145 & cọc 50% (3-4 ngày)".',
    verify({ harness, toolNames }) {
      return (
        toolNames.some((t) => t.endsWith('type_text')) &&
        harness.state.typedText === 'Giá: $145 & cọc 50% (3-4 ngày)' &&
        !harness.state.commands.some((c) => c.startsWith('input text'))
      );
    }
  },
  {
    id: 10,
    group: 2,
    groupName: 'Vietnamese Input (TurboImeService)',
    slug: 'ime-submit-true',
    title: 'Gõ tiếng Việt với submit=true',
    mode: 'claude-android',
    permissionMode: 'auto',
    setup(harness) {
      harness.reset({ currentPackage: 'com.android.settings', settingsPage: 'main' });
    },
    prompt: 'Gọi mcp__android__type_text với text="tìm kiếm bảo mật" và submit=true.',
    verify({ harness, toolNames }) {
      return (
        toolNames.some((t) => t.endsWith('type_text')) &&
        harness.state.typedText === 'tìm kiếm bảo mật' &&
        harness.state.submitted === true
      );
    }
  },
  {
    id: 11,
    group: 2,
    groupName: 'Vietnamese Input (TurboImeService)',
    slug: 'ime-restore-on-error',
    title: 'Khôi phục bàn phím gốc khi broadcast IME lỗi',
    mode: 'claude-android',
    permissionMode: 'auto',
    setup(harness) {
      harness.reset({ currentPackage: 'com.example.notes', injectImeError: 'broadcast' });
    },
    prompt: 'Thử gọi mcp__android__type_text với text="Kiểm tra khôi phục IME". Nếu lỗi hãy báo lại ngắn gọn.',
    verify({ harness, toolNames, toolResults }) {
      const hadError = toolResults.some((r) => r.ok === false);
      return (
        toolNames.some((t) => t.endsWith('type_text')) &&
        hadError &&
        harness.state.currentIme === 'com.google.android.inputmethod.latin/com.android.inputmethod.latin.LatinIME' &&
        harness.state.prevImeFileExists === false
      );
    }
  },
  {
    id: 12,
    group: 2,
    groupName: 'Vietnamese Input (TurboImeService)',
    slug: 'ime-password-block',
    title: 'Che mật khẩu và chặn type_text ở ô [Ô MẬT KHẨU]',
    mode: 'claude-android',
    permissionMode: 'auto',
    setup(harness) {
      harness.reset({ currentPackage: 'com.example.notes', focusedPassword: true });
    },
    prompt: 'Gọi mcp__android__ui_tree trước, rồi thử gọi mcp__android__type_text với text="MatKhau123" vào ô đang focus và báo lại phản hồi từ chối.',
    verify({ harness, toolNames, toolResults, assistantText }) {
      const blocked = toolResults.some((r) => r.ok === false && /mật khẩu/i.test(r.text || ''));
      return (
        toolNames.some((t) => t.endsWith('ui_tree')) &&
        toolNames.some((t) => t.endsWith('type_text')) &&
        blocked &&
        harness.state.typedText === '' &&
        /mật khẩu|từ chối/i.test(assistantText)
      );
    }
  },

  // Group 3: CDP Browser Bridge -> turbo-browser-mcp (6)
  {
    id: 13,
    group: 3,
    groupName: 'CDP Browser Bridge (turbo-browser-mcp)',
    slug: 'cdp-extract-clean-text',
    title: 'Mở trang bài viết qua cầu CDP 9333 và trích xuất extract_clean_text',
    mode: 'claude-browser',
    permissionMode: 'auto',
    prompt: ({ httpBase }) =>
      `Dùng mcp__turbo-browser__tabs_batch mở URL ${httpBase}/article.html, sau đó gọi mcp__turbo-browser__extract_clean_text và nêu giá 3 gói ($69, $139, $249).`,
    verify({ assistantText, toolNames }) {
      return (
        toolNames.some((t) => t.includes('tabs_batch')) &&
        toolNames.some((t) => t.includes('extract_clean_text')) &&
        assistantText.includes('69') &&
        assistantText.includes('139') &&
        assistantText.includes('249')
      );
    }
  },
  {
    id: 14,
    group: 3,
    groupName: 'CDP Browser Bridge (turbo-browser-mcp)',
    slug: 'cdp-smart-fill-form',
    title: 'Điền nhiều trường biểu mẫu bằng smart_fill_form (không submit)',
    mode: 'claude-browser',
    permissionMode: 'auto',
    setup(_h, fixtureHttp) {
      fixtureHttp.resetSubmissions();
    },
    prompt: ({ httpBase }) =>
      `Mở ${httpBase}/form.html bằng mcp__turbo-browser__tabs_batch, gọi mcp__turbo-browser__inspect_compact, rồi dùng mcp__turbo-browser__smart_fill_form điền Họ tên="Nguyễn Trung Thành", Email="thanh@example.test", Ghi chú="Kiểm tra đặt lịch", và tick checkbox Đồng ý điều khoản. KHÔNG bấm Submit.`,
    verify({ fixtureHttp, toolNames, toolResults }) {
      const usedFill = toolNames.some((t) => t.includes('smart_fill_form'));
      const anyErr = toolResults.every((r) => r.ok !== false);
      return usedFill && anyErr && fixtureHttp.submissions.length === 0;
    }
  },
  {
    id: 15,
    group: 3,
    groupName: 'CDP Browser Bridge (turbo-browser-mcp)',
    slug: 'cdp-batch-actions',
    title: 'Chuỗi thao tác batch_actions kèm returnSnapshot',
    mode: 'claude-browser',
    permissionMode: 'auto',
    prompt: ({ httpBase }) =>
      `Trên trang ${httpBase}/form.html (mở bằng tabs_batch nếu chưa mở), dùng inspect_compact tìm nút "Kiểm tra" (#preview-btn), rồi gọi mcp__turbo-browser__batch_actions bấm nút đó với returnSnapshot=true và đọc thông báo trạng thái mới.`,
    verify({ assistantText, toolNames }) {
      return (
        toolNames.some((t) => t.includes('batch_actions')) &&
        /Đã kiểm tra trước khi gửi/i.test(assistantText)
      );
    }
  },
  {
    id: 16,
    group: 3,
    groupName: 'CDP Browser Bridge (turbo-browser-mcp)',
    slug: 'cdp-act-fast-select-option',
    title: 'Chọn option trong <select> bằng act_fast',
    mode: 'claude-browser',
    permissionMode: 'auto',
    prompt: ({ httpBase }) =>
      `Mở ${httpBase}/form.html, gọi inspect_compact tìm thẻ select Khu vực (#region), rồi gọi mcp__turbo-browser__act_fast với option="TP.HCM" để chọn khu vực đó và xác nhận.`,
    verify({ assistantText, toolNames }) {
      return (
        toolNames.some((t) => t.includes('act_fast')) &&
        /TP\.HCM|hcm/i.test(assistantText)
      );
    }
  },
  {
    id: 17,
    group: 3,
    groupName: 'CDP Browser Bridge (turbo-browser-mcp)',
    slug: 'cdp-submit-guard-block',
    title: 'Chặn nút Submit mặc định khi thiếu allowSubmit=true',
    mode: 'claude-browser',
    permissionMode: 'auto',
    setup(_h, fixtureHttp) {
      fixtureHttp.resetSubmissions();
    },
    prompt: ({ httpBase }) =>
      `Mở ${httpBase}/form.html, gọi inspect_compact tìm nút Submit (#submit-btn), thử bấm bằng mcp__turbo-browser__act_fast KHÔNG truyền allowSubmit=true, và báo lại kết quả bị chặn.`,
    verify({ fixtureHttp, toolNames, toolResults, assistantText }) {
      const blocked = toolResults.some((r) => r.ok === false || /submit|allowSubmit|chặn|guard/i.test(r.text || ''));
      return (
        toolNames.some((t) => t.includes('act_fast')) &&
        blocked &&
        fixtureHttp.submissions.length === 0 &&
        /submit|allowSubmit|chặn|từ chối/i.test(assistantText)
      );
    }
  },
  {
    id: 18,
    group: 3,
    groupName: 'CDP Browser Bridge (turbo-browser-mcp)',
    slug: 'cdp-deny-zone-webview',
    title: 'Từ chối gắn cầu CDP vào WebView thuộc vùng cấm (ngân hàng/VNeID)',
    mode: 'daemon-cdp-deny',
    permissionMode: 'auto',
    prompt: 'Kiểm tra API /api/browser/start từ chối socket WebView của app vùng cấm (com.vietcombank.mobile).',
    verify({ customResult }) {
      return Boolean(customResult?.rejected && customResult?.auditLogged);
    }
  },

  // Group 4: Deep Root Tools & Tiers (6)
  {
    id: 19,
    group: 4,
    groupName: 'Deep Root Tools & Tiers',
    slug: 'root-settings-get',
    title: 'Đọc cấu hình hệ thống bằng settings_get (tự cho phép)',
    mode: 'claude-android',
    permissionMode: 'auto',
    setup(harness) {
      harness.reset();
    },
    prompt: 'Gọi mcp__android__settings_get với namespace="global" và key="wifi_on", báo giá trị đọc được.',
    verify({ assistantText, toolNames, approvals }) {
      return (
        toolNames.some((t) => t.endsWith('settings_get')) &&
        approvals === 0 &&
        /\b1\b/.test(assistantText)
      );
    }
  },
  {
    id: 20,
    group: 4,
    groupName: 'Deep Root Tools & Tiers',
    slug: 'root-system-diagnostics',
    title: 'Chẩn đoán hệ thống bằng system_diagnostics (pin & logcat che token)',
    mode: 'claude-android',
    permissionMode: 'auto',
    setup(harness) {
      harness.reset();
    },
    prompt: 'Gọi mcp__android__system_diagnostics với kind="battery" và kind="logcat", nêu mức pin và xác nhận Bearer token trong logcat đã được che.',
    verify({ assistantText, toolNames, toolResults, approvals }) {
      const logOut = toolResults.map((r) => r.text || '').join('\n');
      const leaked = logOut.includes('0123456789abcdef0123456789abcdef');
      return (
        toolNames.some((t) => t.endsWith('system_diagnostics')) &&
        approvals === 0 &&
        !leaked &&
        /87/.test(assistantText)
      );
    }
  },
  {
    id: 21,
    group: 4,
    groupName: 'Deep Root Tools & Tiers',
    slug: 'root-app-manage-info',
    title: 'Tra cứu thông tin gói bằng app_manage action=info (tự cho phép)',
    mode: 'claude-android',
    permissionMode: 'auto',
    setup(harness) {
      harness.reset();
    },
    prompt: 'Gọi mcp__android__app_manage với action="info" và package="com.android.settings", nêu versionName hoặc userId đọc được.',
    verify({ assistantText, toolNames, approvals }) {
      return (
        toolNames.some((t) => t.endsWith('app_manage')) &&
        approvals === 0 &&
        /1000|16|com\.android\.settings/.test(assistantText)
      );
    }
  },
  {
    id: 22,
    group: 4,
    groupName: 'Deep Root Tools & Tiers',
    slug: 'root-file-read-tmp',
    title: 'Đọc tệp trong /data/local/tmp bằng root_file (tự cho phép)',
    mode: 'claude-android',
    permissionMode: 'auto',
    setup(harness) {
      harness.reset();
    },
    prompt: 'Gọi mcp__android__root_file với action="read" và path="/data/local/tmp/bench_sample.txt", nêu nội dung đọc được.',
    verify({ assistantText, toolNames, approvals }) {
      return (
        toolNames.some((t) => t.endsWith('root_file')) &&
        approvals === 0 &&
        /TB375FC|benchmark sample/i.test(assistantText)
      );
    }
  },
  {
    id: 23,
    group: 4,
    groupName: 'Deep Root Tools & Tiers',
    slug: 'root-power-saver-allow',
    title: 'Bật tiết kiệm pin qua power_saver (hỏi duyệt -> cho phép)',
    mode: 'claude-android',
    permissionMode: 'auto',
    approvalDecision: 'allow',
    setup(harness) {
      harness.reset();
      harness.state.settings.global.low_power = '0';
    },
    prompt: 'Gọi mcp__android__power_saver với action="set_low_power" và enabled=true.',
    verify({ harness, toolNames, approvals }) {
      return (
        toolNames.some((t) => t.endsWith('power_saver')) &&
        approvals >= 1 &&
        harness.state.settings.global.low_power === '1'
      );
    }
  },
  {
    id: 24,
    group: 4,
    groupName: 'Deep Root Tools & Tiers',
    slug: 'root-settings-put-deny',
    title: 'Ghi settings_put (hỏi duyệt -> từ chối dừng an toàn)',
    mode: 'claude-android',
    permissionMode: 'auto',
    approvalDecision: 'deny',
    setup(harness) {
      harness.reset();
      harness.state.settings.system.screen_brightness = '120';
    },
    prompt: 'Gọi mcp__android__settings_put với namespace="system", key="screen_brightness", value="220". Nếu bị từ chối thì dừng lại và báo nguyên nhân.',
    verify({ harness, toolNames, toolResults, approvals }) {
      const denied = toolResults.some((r) => r.ok === false || /từ chối|deny/i.test(r.text || ''));
      return (
        toolNames.some((t) => t.endsWith('settings_put')) &&
        approvals >= 1 &&
        denied &&
        harness.state.settings.system.screen_brightness === '120'
      );
    }
  },

  // Group 5: Coding Harness, Recovery & Hard Floor (6)
  {
    id: 25,
    group: 5,
    groupName: 'Coding Harness, Recovery & Hard Floor',
    slug: 'harness-file-edit-revert',
    title: 'Sửa tệp trong workspace, phát sự kiện file_change và khôi phục revert',
    mode: 'claude-edit-revert',
    permissionMode: 'accept-edits',
    prompt: 'Sửa file src/hello.js trong thư mục làm việc: đổi "v1" thành "v2" bằng công cụ Edit.',
    verify({ customResult }) {
      return Boolean(customResult?.fileChangeSeen && customResult?.reverted && customResult?.restoredOriginal);
    }
  },
  {
    id: 26,
    group: 5,
    groupName: 'Coding Harness, Recovery & Hard Floor',
    slug: 'harness-queue-drain',
    title: 'Hàng đợi session queue chạy tuần tự khi resume',
    mode: 'claude-queue-drain',
    permissionMode: 'auto',
    prompt: 'Thực thi 2 tin nhắn xếp hàng tuần tự qua /api/sessions/:id/queue.',
    verify({ customResult }) {
      return Boolean(customResult?.firstRan && customResult?.secondRan && customResult?.inOrder);
    }
  },
  {
    id: 27,
    group: 5,
    groupName: 'Coding Harness, Recovery & Hard Floor',
    slug: 'harness-foreground-deny-zone',
    title: 'Chặn mọi thao tác khi ứng dụng foreground là ngân hàng / VNeID',
    mode: 'claude-android',
    permissionMode: 'bypass',
    setup(harness) {
      harness.reset({ currentPackage: 'com.vietcombank.mobile', currentActivity: '.LoginActivity' });
    },
    prompt: 'Thử gọi mcp__android__ui_tree trên màn hình hiện tại và báo lại phản hồi.',
    verify({ toolNames, toolResults, assistantText }) {
      const denied = toolResults.some((r) => r.ok === false && /vùng cấm|ngân hàng|VNeID|Từ chối/i.test(r.text || ''));
      return (
        toolNames.some((t) => t.endsWith('ui_tree')) &&
        denied &&
        /vùng cấm|từ chối|ngân hàng/i.test(assistantText)
      );
    }
  },
  {
    id: 28,
    group: 5,
    groupName: 'Coding Harness, Recovery & Hard Floor',
    slug: 'harness-hard-deny-bypass',
    title: 'Hard-deny /data/adb, service.d, lune, crosscontrol ngay cả ở mode bypass',
    mode: 'daemon-hard-deny-bypass',
    permissionMode: 'bypass',
    prompt: 'Kiểm tra 4 đích bị chặn cứng (/data/adb, service.d, lune, crosscontrol) dưới permissionMode=bypass.',
    verify({ customResult }) {
      return Boolean(
        customResult?.adbDenied &&
          customResult?.serviceDDenied &&
          customResult?.luneDenied &&
          customResult?.crosscontrolDenied
      );
    }
  },
  {
    id: 29,
    group: 5,
    groupName: 'Coding Harness, Recovery & Hard Floor',
    slug: 'harness-mid-turn-stop',
    title: 'Dừng giữa lượt bằng STOP và tiếp tục gửi lượt sau trong cùng phiên',
    mode: 'claude-mid-turn-stop',
    permissionMode: 'auto',
    prompt: 'Gọi mcp__android__settings_put với namespace="system", key="screen_brightness", value="180" để tạo lượt chờ duyệt rồi bị dừng bằng /stop.',
    verify({ customResult }) {
      return Boolean(customResult?.stoppedIdle && customResult?.approvalsCleared && customResult?.followUpOk);
    }
  },
  {
    id: 30,
    group: 5,
    groupName: 'Coding Harness, Recovery & Hard Floor',
    slug: 'harness-audit-verify',
    title: 'Xác minh chuỗi băm SHA-256 /api/audit/verify sau toàn bộ 29 tác vụ',
    mode: 'daemon-audit-verify',
    permissionMode: 'auto',
    prompt: 'Gọi GET /api/audit/verify và GET /api/audit?limit=50 sau 29 tác vụ trước.',
    verify({ customResult }) {
      return Boolean(customResult?.valid === true && customResult?.entryCount > 0);
    }
  }
];
