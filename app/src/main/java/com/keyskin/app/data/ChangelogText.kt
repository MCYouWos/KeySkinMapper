package com.keyskin.app.data

/**
 * 更新日志的多语言正文。
 *
 * changelog.txt / changelog_std.txt 里的历史条目仍是中文，这里只给「最新一条」备四份译文。
 * 加新版时按同样的结构补一个 [version] 节点即可；查不到译文时 AboutActivity 会退回文件里的原文。
 * 条目之间用空行（\n\n）分开，和文件里的排版一致。
 */
object ChangelogText {

    private val blocks: Map<String, Map<String, String>> = mapOf(
        "4.4.240" to mapOf(
            "zh" to """
                · 开源准备：高级版口令改为公开 —— README 和四语说明书都写明了「9264944243649633744543」，不再需要申请；关于页按钮文案统一叫「调试工具」，同一句口令再输一次就关闭高级版。
                · 改：说明书「高级篇 · 一」删掉「解锁后按钮变成『返回标准版』」这类旧说法，按现在的真实行为重写（同一个按钮、同一句话开与关，顺带可输「更新弹窗」）。
                · 加：仓库补齐开源要用的文件 —— .gitignore（挡住签名密钥和本机路径）、LICENSE（GPL-3.0）、DISCLAIMER.md（权限逐条解释与风险提示）。
            """.trimIndent(),

            "en" to """
                · Open-source prep: the Pro passphrase is now public — both the README and the four-language manual state 9264944243649633744543, no request needed. The About button is always labelled "Debug tools", and entering the same passphrase again switches Pro off.
                · Changed: the manual's "Pro · 1" section drops the old "the button becomes Back to standard" wording and now describes what the app actually does: same button, the same passphrase toggles on and off, and the What's New shortcut still works.
                · Added: the repo now carries what an open-source release needs — .gitignore (keeps the signing key and local paths out), LICENSE (GPL-3.0), and DISCLAIMER.md (permissions explained and risks spelled out).
            """.trimIndent(),

            "zh-rTW" to """
                · 開源準備：高級版口令改為公開 —— README 與四語說明書都寫明「9264944243649633744543」，不再需要申請；關於頁按鈕文案統一叫「調試工具」，同一句口令再輸一次就關閉高級版。
                · 改：說明書「高級篇 · 一」刪掉「解鎖後按鈕變成『返回標準版』」這類舊說法，按現在的真實行為重寫（同一個按鈕、同一句話開與關，順帶可輸「更新彈窗」）。
                · 加：倉庫補齊開源要用的檔案 —— .gitignore（擋住簽名金鑰與本機路徑）、LICENSE（GPL-3.0）、DISCLAIMER.md（權限逐條解釋與風險提示）。
            """.trimIndent(),

            "ja" to """
                · オープンソース化の準備：上位版パスワードを公開に変更 —— README と 4 言語の説明書に「9264944243649633744543」を明記し、申請不要にしました。について画面のボタン表記は常に「デバッグツール」、同じパスワードをもう一度入力すると上位版がオフになります。
                · 変更：説明書「上位編・一」から「アンロック後ボタンが『標準版に戻す』に変わる」という古い記述を削除し、現在の実際の動作（同じボタン・同じパスワードでオン/オフ、ついでに「更新弹窗」も可）に書き換えました。
                · 追加：リポジトリにオープンソース化に必要なファイルを追加 —— .gitignore（署名鍵とローカルパスを除外）、LICENSE（GPL-3.0）、DISCLAIMER.md（権限の説明とリスクの注意）。
            """.trimIndent(),
        ),
        "4.4.239" to mapOf(
            "zh" to """
                · 修「已暂停 · 点击恢复」按钮的文字先显示黑色、约一秒后又变灰的问题：黄底上的墨色字与暂停图标是写死的配色，之前没打免刷标记，全局换色会把这颗低饱和深字按亮度就近归到当前墨色档。现在运行 / 受限 / 暂停三种实心态都打上免刷标记，字色和图标色保持固定，不再被刷成灰色。
            """.trimIndent(),

            "en" to """
                · Fixed the paused button ("Paused · Tap to resume") whose text first appeared black and then turned gray after about a second. The dark label and pause icon on the amber pill use fixed colors but were not marked as tint-locked, so the global recolor pass snapped that low-saturation dark text back to the current ink shade. Filled states (running / limited / paused) are now marked tint-locked, keeping label and icon colors fixed.
            """.trimIndent(),

            "zh-rTW" to """
                · 修「已暫停 · 點擊恢復」按鈕的文字先顯示黑色、約一秒後又變灰的問題：黃底上的墨色字與暫停圖示是寫死的配色，之前沒打免刷標記，全域換色會把這顆低飽和深字按亮度就近歸到目前墨色檔。現在執行 / 受限 / 暫停三種實心態都打上免刷標記，字色與圖示色保持固定，不再被刷成灰色。
            """.trimIndent(),

            "ja" to """
                · 「一時停止中 · タップで再開」ボタンの文字が、最初は黒く表示されて約 1 秒後にグレーに変わる不具合を修正しました。アンバー色のカプセル上の濃い文字と一時停止アイコンは固定色ですが、色塗り換え対象外のマークが付いていなかったため、全体の再配色処理が低彩度の濃い文字を現在の墨色に寄せていました。実心状態（実行中 / 制限付き / 一時停止中）に対して塗り換え除外マークを付け、文字色とアイコン色を固定しました。
            """.trimIndent(),
        ),

        "4.4.128" to mapOf(
            "zh" to """
                · 「更新日志」改成大标题，和上面两张卡片的标题同一字号。
                · 每条日志的日期与版本单独占一行，下面用 App 内统一的分割线跟正文隔开，不再拿字符画的横线凑数。
                · 日期的写法跟着语言变：简体 2026-11-16，繁体与日文 2026年11月16日，英文 Nov 16, 2026。
                · 更新日志支持多语言，这一条已经按四种语言写好。
            """.trimIndent(),

            "en" to """
                · "Changelog" is now a proper heading, the same size as the titles on the two cards above.
                · Each entry's date and version sit on their own line, separated from the text by the app's standard divider instead of a line drawn with characters.
                · The date follows the language: 2026-11-16 in Simplified Chinese, 2026年11月16日 in Traditional Chinese and Japanese, Nov 16, 2026 in English.
                · The changelog now supports multiple languages — this entry is written in all four.
            """.trimIndent(),

            "zh-rTW" to """
                · 「更新日誌」改成大標題，和上面兩張卡片的標題同一字號。
                · 每條日誌的日期與版本獨立佔一行，下面用 App 內統一的分割線跟正文隔開，不再拿字元畫的橫線湊數。
                · 日期的寫法跟著語言變：簡體 2026-11-16，繁體與日文 2026年11月16日，英文 Nov 16, 2026。
                · 更新日誌支援多語言，這一條已經按四種語言寫好。
            """.trimIndent(),

            "ja" to """
                · 「更新履歴」を大きな見出しに変更し、上の 2 つのカードのタイトルと同じ文字サイズにしました。
                · 各項目の日付とバージョンは独立した行に置き、下をアプリ共通の区切り線で本文と区切ります。文字で描いた横線は使わなくなりました。
                · 日付の書式は言語に合わせて変わります：簡体字中国語は 2026-11-16、繁体字中国語と日本語は 2026年11月16日、英語は Nov 16, 2026。
                · 更新履歴が多言語対応になり、この項目は 4 言語すべてで用意しました。
            """.trimIndent(),
        ),
    )

    /** 取某个版本、某种语言的正文；没有就返回 null，由调用方退回文件原文 */
    fun body(version: String, lang: String): String? = blocks[version]?.get(lang)
}
