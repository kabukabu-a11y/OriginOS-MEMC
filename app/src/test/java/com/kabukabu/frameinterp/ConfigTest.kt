package com.kabukabu.frameinterp

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.Locale

class ConfigTest {

    private var savedLangOverride: String? = null
    private lateinit var savedLocale: Locale

    @Before
    fun setUp() {
        savedLangOverride = Config.langOverride
        savedLocale = Locale.getDefault()
    }

    @After
    fun tearDown() {
        Config.langOverride = savedLangOverride
        Locale.setDefault(savedLocale)
    }

    @Test
    fun keepAliveCmdContainsExactCommandsAndReadBack() {
        val pkg = "com.kabukabu.frameinterp"
        val expected =
            "appops set $pkg RUN_IN_BACKGROUND allow; " +
            "appops set $pkg RUN_ANY_IN_BACKGROUND allow; " +
            "cmd appops set $pkg AUTO_REVOKE_PERMISSIONS_IF_UNUSED ignore; " +
            "dumpsys deviceidle whitelist +$pkg; " +
            "am set-standby-bucket $pkg active; " +
            "echo keep-alive:; " +
            "dumpsys deviceidle whitelist | grep -F $pkg; " +
            "cmd appops get $pkg RUN_ANY_IN_BACKGROUND; " +
            "am get-standby-bucket $pkg; echo done"
        assertEquals(expected, Config.keepAliveCmd(pkg))
    }

    @Test
    fun keepAliveCmdInterpolatesPackageInEverySlot() {
        val pkg = "com.example.game"
        val cmd = Config.keepAliveCmd(pkg)
        assertEquals(8, Regex(Regex.escape(pkg)).findAll(cmd).count())
        assertTrue(cmd.contains("dumpsys deviceidle whitelist +$pkg;"))
        assertTrue(cmd.contains("grep -F $pkg;"))
        assertFalse(cmd.contains("com.kabukabu.frameinterp"))
    }

    @Test
    fun bgTweakCommandsMatchToolkitSpecs() {
        assertEquals("device_config put activity_manager max_cached_processes 64",
            Config.BG_MAX_CACHED_ON)
        assertEquals("device_config delete activity_manager max_cached_processes",
            Config.BG_MAX_CACHED_OFF)
        assertEquals("settings put global app_standby_enabled 1", Config.BG_APP_STANDBY_ON)
        assertEquals("settings put global app_standby_enabled 0", Config.BG_APP_STANDBY_OFF)
        assertEquals("am kill-all", Config.BG_KILL_ALL)
        assertEquals("dumpsys deviceidle force-idle", Config.BG_FORCE_IDLE)
        assertTrue(Config.bgReadCmd().contains(
            "device_config get activity_manager max_cached_processes"))
        assertTrue(Config.bgReadCmd().contains("settings get global app_standby_enabled"))
    }

    @Test
    fun bgValueParsingAndOnState() {
        val out = "max_cached=64\napp_standby=1"
        assertEquals("64", Config.parseBgValue(out, "max_cached"))
        assertEquals("1", Config.parseBgValue(out, "app_standby"))
        assertTrue(Config.bgMaxCachedOn(Config.parseBgValue(out, "max_cached")))
        assertTrue(Config.bgAppStandbyOn(Config.parseBgValue(out, "app_standby")))

        val unset = "max_cached=null\napp_standby=null"
        assertEquals("null", Config.parseBgValue(unset, "max_cached"))
        assertFalse(Config.bgMaxCachedOn(Config.parseBgValue(unset, "max_cached")))
        assertFalse(Config.bgAppStandbyOn(Config.parseBgValue(unset, "app_standby")))

        val reverted = "max_cached=null\napp_standby=0"
        assertFalse(Config.bgAppStandbyOn(Config.parseBgValue(reverted, "app_standby")))

        // Other values are shown as-is and do not count as this toggle being on.
        assertFalse(Config.bgMaxCachedOn("32"))
        assertFalse(Config.bgMaxCachedOn(null))
        assertFalse(Config.bgAppStandbyOn(null))
        assertNull(Config.parseBgValue("", "max_cached"))
        assertNull(Config.parseBgValue("error: something", "app_standby"))
        // Prefix keys must not bleed into each other.
        assertNull(Config.parseBgValue("max_cached_extra=64", "max_cached"))
    }

    @Test
    fun pkgAliasesHasExpectedEntriesAndInvariants() {
        val aliases = Config.pkgAliases
        assertEquals(18, aliases.size)
        assertEquals("com.miHoYo.Nap", aliases["com.HoYoverse.Nap"])
        assertEquals("com.miHoYo.hkrpg", aliases["com.HoYoverse.hkrpgoversea"])
        assertEquals("com.miHoYo.bh3", aliases["com.miHoYo.bh3global"])
        assertEquals("com.miHoYo.bh3", aliases["com.miHoYo.bh3oversea"])
        assertEquals("com.miHoYo.bh3", aliases["com.miHoYo.bh3rdJP"])
        assertEquals("com.kurogame.mingchao", aliases["com.kurogame.wutheringwaves.global"])
        assertEquals("com.kurogame.haru.hero", aliases["com.kurogame.gplay.punishing.grayraven.en"])
        assertEquals("com.netease.x19", aliases["com.mojang.minecraftpe"])
        assertEquals("com.tencent.tmgp.supercell.hayday", aliases["com.supercell.hayday"])
        assertNull(aliases["com.miHoYo.GenshinImpact"])

        for ((globalPkg, cnPkg) in aliases) {
            assertTrue("global key empty", globalPkg.isNotBlank())
            assertTrue("cn value empty", cnPkg.isNotBlank())
            assertTrue("alias maps to itself: $globalPkg", globalPkg != cnPkg)
            assertFalse("whitespace in key: $globalPkg", globalPkg.any { it.isWhitespace() })
            assertFalse("whitespace in value: $cnPkg", cnPkg.any { it.isWhitespace() })
        }
    }

    @Test
    fun trSelectsLanguageAndFallsBackToEnglish() {
        Config.langOverride = "ja"
        assertEquals("自動", tr("自動", "Auto"))

        Config.langOverride = "en"
        assertEquals("Auto", tr("自動", "Auto"))

        Config.langOverride = "fr"
        assertEquals("Auto", tr("自動", "Auto"))

        val expectedByLang = mapOf(
            "zh" to "自动",
            "id" to "Otomatis",
            "in" to "Otomatis",
            "hi" to "ऑटो",
            "pt" to "Auto",
            "es" to "Auto",
            "ru" to "Авто"
        )
        for ((lang, expected) in expectedByLang) {
            Config.langOverride = lang
            assertEquals("lang=$lang", expected, tr("自動", "Auto"))
        }

        Config.langOverride = "zh"
        assertEquals("Fallback text", tr("翻訳テーブル未登録の文字列", "Fallback text"))
    }

    @Test
    fun trReplacesTemplateNumbersIncludingDottedVersions() {
        Config.langOverride = "zh"
        assertEquals("已添加5个预设", tr("プリセット5件追加", "5 presets added"))
        assertEquals(
            "有新版本 v1.18.1",
            tr("新しいバージョン v1.18.1 がある", "New version v1.18.1 available")
        )
        assertEquals("电量低：30→60", tr("電池少: 30→60", "Low battery: 30→60"))

        Config.langOverride = "id"
        assertEquals("5 preset ditambahkan", tr("プリセット5件追加", "5 presets added"))
        assertEquals(
            "Versi baru v1.18.1 tersedia",
            tr("新しいバージョン v1.18.1 がある", "New version v1.18.1 available")
        )
        assertEquals("baterai rendah: 30→60", tr("電池少: 30→60", "Low battery: 30→60"))

        Config.langOverride = "ru"
        assertEquals(
            "Доступна новая версия v1.18.1",
            tr("新しいバージョン v1.18.1 がある", "New version v1.18.1 available")
        )
    }

    @Test
    fun trFollowsSystemLocaleWhenOverrideIsNull() {
        Config.langOverride = null

        Locale.setDefault(Locale.JAPANESE)
        assertEquals("自動", tr("自動", "Auto"))

        Locale.setDefault(Locale.ENGLISH)
        assertEquals("Auto", tr("自動", "Auto"))

        Locale.setDefault(Locale.SIMPLIFIED_CHINESE)
        assertEquals("自动", tr("自動", "Auto"))
    }

    @Test
    fun modeLabelFormatsSpecialAndNumericPairs() {
        Config.langOverride = "ja"
        assertEquals("自動", Config.modeLabel(-1, 0))
        assertEquals("自動", Config.modeLabel(-1, 120))
        assertEquals("補間なし", Config.modeLabel(0, 0))
        assertEquals("補間なし", Config.modeLabel(0, 60))
        assertEquals("30 → 60 fps", Config.modeLabel(30, 60))
        assertEquals("48 → 144 fps", Config.modeLabel(48, 144))
        assertEquals("60 → 180 fps", Config.modeLabel(60, 180))

        Config.langOverride = "en"
        assertEquals("Auto", Config.modeLabel(-1, 0))
        assertEquals("No interpolation", Config.modeLabel(0, 0))
        assertEquals("60 → 120 fps", Config.modeLabel(60, 120))

        Config.langOverride = "zh"
        assertEquals("自动", Config.modeLabel(-1, 0))
        assertEquals("无插帧", Config.modeLabel(0, 0))
        assertEquals("45 → 90 fps", Config.modeLabel(45, 90))
    }
}
