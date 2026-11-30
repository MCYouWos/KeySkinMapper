package com.keyskin.app.data

/** 常用键码目录：键码数字 + 好读的名字，选择列表和摘要都用它 */
object KeyCatalog {

        /** Android KeyEvent 常用键码（数字, 名字） */
        val COMMON_KEYS: List<Pair<Int, String>> = listOf(
            96 to "BUTTON_A 手柄 A", 97 to "BUTTON_B 手柄 B", 98 to "BUTTON_C 手柄 C",
            99 to "BUTTON_X 手柄 X", 100 to "BUTTON_Y 手柄 Y", 101 to "BUTTON_Z 手柄 Z",
            102 to "BUTTON_L1 左肩键", 103 to "BUTTON_R1 右肩键",
            104 to "BUTTON_L2 左扳机", 105 to "BUTTON_R2 右扳机",
            106 to "BUTTON_THUMBL 左摇杆键", 107 to "BUTTON_THUMBR 右摇杆键",
            108 to "BUTTON_START 开始", 109 to "BUTTON_SELECT 选择", 110 to "BUTTON_MODE",
            19 to "方向 上", 20 to "方向 下", 21 to "方向 左", 22 to "方向 右", 23 to "方向 中/确认",
            66 to "回车", 4 to "返回", 3 to "Home", 187 to "最近任务",
            24 to "音量+", 25 to "音量-", 26 to "电源",
            59 to "左 Shift", 60 to "右 Shift", 113 to "左 Ctrl", 114 to "右 Ctrl",
            57 to "左 Alt", 58 to "右 Alt", 62 to "空格",
            29 to "字母 A", 30 to "字母 B", 31 to "字母 C", 32 to "字母 D", 33 to "字母 E",
            34 to "字母 F", 35 to "字母 G", 36 to "字母 H", 37 to "字母 I", 38 to "字母 J",
            39 to "字母 K", 40 to "字母 L", 41 to "字母 M", 42 to "字母 N", 43 to "字母 O",
            44 to "字母 P", 45 to "字母 Q", 46 to "字母 R", 47 to "字母 S", 48 to "字母 T",
            49 to "字母 U", 50 to "字母 V", 51 to "字母 W", 52 to "字母 X", 53 to "字母 Y",
            54 to "字母 Z",
            7 to "数字 0", 8 to "数字 1", 9 to "数字 2", 10 to "数字 3", 11 to "数字 4",
            12 to "数字 5", 13 to "数字 6", 14 to "数字 7", 15 to "数字 8", 16 to "数字 9",
            131 to "F1", 132 to "F2", 133 to "F3", 134 to "F4",
        )
}
