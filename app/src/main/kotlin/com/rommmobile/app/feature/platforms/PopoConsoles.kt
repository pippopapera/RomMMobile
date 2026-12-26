package com.rommmobile.app.feature.platforms

import androidx.annotation.DrawableRes
import com.rommmobile.app.R

/** Pixel-art hardware for the supported platform slugs and their aliases. */
@DrawableRes
internal fun popoConsole(slug: String): Int? = when (slug.lowercase()) {
    "3do" -> R.drawable.popo_console_3do
    "3ds", "n3ds", "new-nintendo-3ds" -> R.drawable.popo_console_3ds
    "64dd", "n64dd" -> R.drawable.popo_console_64dd
    "acorn-archimedes", "archimedes" -> R.drawable.popo_console_acorn_archimedes
    "adventure-vision", "advision" -> R.drawable.popo_console_adventure_vision
    "amiga", "amiga-cd", "amiga-cd32", "amiga1200", "amiga600", "amigacd32", "commodore-cdtv" -> R.drawable.popo_console_amiga
    "amstrad-cpc", "amstradcpc", "gx4000" -> R.drawable.popo_console_amstrad_cpc
    "apple2", "apple2gs" -> R.drawable.popo_console_apple2
    "arcade", "cps", "cps1", "cps2", "cps3", "fba", "fbneo", "mame", "neogeomvs" -> R.drawable.popo_console_arcade
    "arcadia-2001", "arcadia" -> R.drawable.popo_console_arcadia_2001
    "astrocade", "astrocde" -> R.drawable.popo_console_astrocade
    "atari-st", "atarist" -> R.drawable.popo_console_atari_st
    "atari2600" -> R.drawable.popo_console_atari2600
    "atari5200" -> R.drawable.popo_console_atari5200
    "atari7800" -> R.drawable.popo_console_atari7800
    "atari8bit", "atari800", "atarixe" -> R.drawable.popo_console_atari8bit
    "atomiswave" -> R.drawable.popo_console_atomiswave
    "beena" -> R.drawable.popo_console_beena
    "c-plus-4", "plus4" -> R.drawable.popo_console_c_plus_4
    "c64", "c128" -> R.drawable.popo_console_c64
    "casio-loopy", "loopy" -> R.drawable.popo_console_casio_loopy
    "casio-pv-1000", "pv1000" -> R.drawable.popo_console_casio_pv_1000
    "colecovision" -> R.drawable.popo_console_colecovision
    "creativision", "crvision" -> R.drawable.popo_console_creativision
    "dc", "dreamcast" -> R.drawable.popo_console_dc
    "dos" -> R.drawable.popo_console_dos
    "epoch-game-pocket-computer", "gamepocket" -> R.drawable.popo_console_epoch_game_pocket_computer
    "epoch-super-cassette-vision", "scv" -> R.drawable.popo_console_epoch_super_cassette_vision
    "fairchild-channel-f", "channelf" -> R.drawable.popo_console_fairchild_channel_f
    "fds" -> R.drawable.popo_console_fds
    "fm-towns", "fmtowns" -> R.drawable.popo_console_fm_towns
    "g-and-w", "gameandwatch", "lcdgames" -> R.drawable.popo_console_g_and_w
    "gamate" -> R.drawable.popo_console_gamate
    "game-dot-com", "gamecom" -> R.drawable.popo_console_game_dot_com
    "gamegear" -> R.drawable.popo_console_gamegear
    "gb", "gameboy", "sgb" -> R.drawable.popo_console_gb
    "gba", "gameboyadvance" -> R.drawable.popo_console_gba
    "gbc", "gameboycolor" -> R.drawable.popo_console_gbc
    "genesis", "md", "megadrive", "megadrivejp" -> R.drawable.popo_console_genesis
    "gizmondo" -> R.drawable.popo_console_gizmondo
    "gp2x" -> R.drawable.popo_console_gp2x
    "gp32" -> R.drawable.popo_console_gp32
    "hartung", "gmaster" -> R.drawable.popo_console_hartung
    "intellivision" -> R.drawable.popo_console_intellivision
    "interton-vc-4000", "vc4000" -> R.drawable.popo_console_interton_vc_4000
    "jaguar", "atarijaguar", "atarijaguarcd" -> R.drawable.popo_console_jaguar
    "leapster" -> R.drawable.popo_console_leapster
    "lynx", "atarilynx" -> R.drawable.popo_console_lynx
    "mega-duck-slash-cougar-boy", "megaduck" -> R.drawable.popo_console_mega_duck_slash_cougar_boy
    "msx", "msx1" -> R.drawable.popo_console_msx
    "msx2", "msxturbor" -> R.drawable.popo_console_msx2
    "n64", "nintendo64" -> R.drawable.popo_console_n64
    "naomi", "naomi2", "naomigd" -> R.drawable.popo_console_naomi
    "nds", "nintendo-ds", "nintendo-dsi" -> R.drawable.popo_console_nds
    "neo-geo-pocket", "ngp" -> R.drawable.popo_console_neo_geo_pocket
    "neo-geo-pocket-color", "ngpc" -> R.drawable.popo_console_neo_geo_pocket_color
    "neogeoaes", "neogeo" -> R.drawable.popo_console_neogeoaes
    "neogeocd", "neogeocdjp" -> R.drawable.popo_console_neogeocd
    "nes", "famicom" -> R.drawable.popo_console_nes
    "ngage" -> R.drawable.popo_console_ngage
    "ngc", "gamecube", "gc" -> R.drawable.popo_console_ngc
    "nuon" -> R.drawable.popo_console_nuon
    "odyssey-2" -> R.drawable.popo_console_odyssey_2
    "pc-8800-series", "pc88" -> R.drawable.popo_console_pc_8800_series
    "pc-9800-series", "pc98" -> R.drawable.popo_console_pc_9800_series
    "pcfx" -> R.drawable.popo_console_pcfx
    "philips-cd-i", "cdi", "cdimono1" -> R.drawable.popo_console_philips_cd_i
    "pocket-challenge-v2", "pcv2" -> R.drawable.popo_console_pocket_challenge_v2
    "pocket-challenge-w", "pcw" -> R.drawable.popo_console_pocket_challenge_w
    "pokemon-mini", "pokemini" -> R.drawable.popo_console_pokemon_mini
    "ps2" -> R.drawable.popo_console_ps2
    "ps3" -> R.drawable.popo_console_ps3
    "psp" -> R.drawable.popo_console_psp
    "psvita" -> R.drawable.popo_console_psvita
    "psx", "playstation", "ps1" -> R.drawable.popo_console_psx
    "rca-studio-ii", "studio2" -> R.drawable.popo_console_rca_studio_ii
    "satellaview" -> R.drawable.popo_console_satellaview
    "saturn", "saturnjp" -> R.drawable.popo_console_saturn
    "scummvm" -> R.drawable.popo_console_scummvm
    "sega-pico", "segapico" -> R.drawable.popo_console_sega_pico
    "sega32", "sega32x", "sega32xjp", "sega32xna" -> R.drawable.popo_console_sega32
    "segacd", "megacd", "megacdjp" -> R.drawable.popo_console_segacd
    "sg1000", "sg-1000" -> R.drawable.popo_console_sg1000
    "sharp-x1", "x1" -> R.drawable.popo_console_sharp_x1
    "sharp-x68000", "x68000" -> R.drawable.popo_console_sharp_x68000
    "sms", "mark3", "mastersystem" -> R.drawable.popo_console_sms
    "snes", "sfam", "sfc", "snesna" -> R.drawable.popo_console_snes
    "sufami-turbo", "sufami" -> R.drawable.popo_console_sufami_turbo
    "super-acan", "supracan" -> R.drawable.popo_console_super_acan
    "supergrafx" -> R.drawable.popo_console_supergrafx
    "supervision" -> R.drawable.popo_console_supervision
    "switch", "switch-2" -> R.drawable.popo_console_switch
    "tg16", "pcengine" -> R.drawable.popo_console_tg16
    "turbografx-16-slash-pc-engine-cd", "pcenginecd", "tg-cd" -> R.drawable.popo_console_turbografx_16_slash_pc_engine_cd
    "vectrex" -> R.drawable.popo_console_vectrex
    "vic-20", "vic20" -> R.drawable.popo_console_vic_20
    "videopac-g7400" -> R.drawable.popo_console_videopac_g7400
    "virtualboy" -> R.drawable.popo_console_virtualboy
    "vsmile" -> R.drawable.popo_console_vsmile
    "wii" -> R.drawable.popo_console_wii
    "wiiu" -> R.drawable.popo_console_wiiu
    "win", "windows", "windows3x", "windows9x" -> R.drawable.popo_console_win
    "wonderswan" -> R.drawable.popo_console_wonderswan
    "wonderswan-color", "wonderswancolor" -> R.drawable.popo_console_wonderswan_color
    "xbox" -> R.drawable.popo_console_xbox
    "xbox360" -> R.drawable.popo_console_xbox360
    "zxs", "zx81", "zxnext", "zxspectrum" -> R.drawable.popo_console_zxs
    else -> null
}
