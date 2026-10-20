"""Generates res/values{,-night}/palettes.xml: one theme overlay per palette.
Values come from the Gemini redesign prototype plus the original teal palette.
Run: python3 tools/gen_palettes.py (from the project root)."""
import os

def mix(a, b, t=0.5):
    a = [int(a[i:i+2], 16) for i in (1, 3, 5)]; b = [int(b[i:i+2], 16) for i in (1, 3, 5)]
    return "#" + "".join(f"{round(x + (y - x) * t):02X}" for x, y in zip(a, b))

P = {
 "Original": dict(
  light=dict(bg="#F6F8F7", surface="#FFFFFF", tonal="#EAEFED", text="#1A2421", text2="#53635E", muted="#7C8A86",
    primary="#2F6B60", onPrimary="#FFFFFF", pc="#D8ECE7", onPc="#0E2E27", secondary="#4A6B82", sc="#DCE8F0", onSc="#142A38",
    accent="#6B5E82", ac="#E8E0F0", border="#DFE7E4", borderStrong="#C5D1CD", g1="#F6F9F8", g2="#EBF2F0", g3="#DFECE8"),
  dark=dict(bg="#121817", surface="#1A2220", tonal="#242F2C", text="#E6EFEC", text2="#A3B5AF", muted="#77887F",
    primary="#82C4B7", onPrimary="#0B332C", pc="#1D4B42", onPc="#D8ECE7", secondary="#95B8D1", sc="#233E52", onSc="#DCE8F0",
    accent="#C2B5D8", ac="#3A3248", border="#2B3834", borderStrong="#3D4D48", g1="#151F1D", g2="#182623", g3="#1C2E2A")),
 "Eucalyptus": dict(
  light=dict(bg="#F6F5F0", surface="#FFFFFF", tonal="#ECEBE4", text="#17221E", text2="#52615B", muted="#7A8A83",
    primary="#215E52", onPrimary="#FFFFFF", pc="#D5ECE6", onPc="#0B2923", secondary="#436278", sc="#DAE7F2", onSc="#122838",
    accent="#C86446", ac="#FCE6DF", border="#E2E4DD", borderStrong="#C5CBC5", g1="#E6F3EF", g2="#D5ECE6", g3="#F6F5F0"),
  dark=dict(bg="#0F1715", surface="#182420", tonal="#21302B", text="#ECF2EF", text2="#A7B8B1", muted="#768A82",
    primary="#6CC6B4", onPrimary="#082922", pc="#1D463E", onPc="#C8EFE6", secondary="#89B4D4", sc="#223847", onSc="#D4E7F7",
    accent="#E88D72", ac="#4A271D", border="#263631", borderStrong="#374D46", g1="#152924", g2="#1B3630", g3="#0F1715")),
 "Kyoto": dict(
  light=dict(bg="#F8F4EC", surface="#FFFDF9", tonal="#EFE9DD", text="#21261F", text2="#596155", muted="#858C80",
    primary="#3A5A40", onPrimary="#FFFFFF", pc="#DDE9DF", onPc="#16291A", secondary="#9C5A3C", sc="#F6E3D8", onSc="#3B1D0F",
    accent="#B56545", ac="#F9E5DC", border="#E6DFD1", borderStrong="#CFC6B4", g1="#EDF2EB", g2="#E0E9DF", g3="#F8F4EC"),
  dark=dict(bg="#141713", surface="#1D211B", tonal="#272C24", text="#F2EFE9", text2="#B5B8AE", muted="#82877C",
    primary="#94C29B", onPrimary="#122616", pc="#29422E", onPc="#DDF0E0", secondary="#E09F7D", sc="#452A1C", onSc="#FADFD0",
    accent="#E59878", ac="#4A291B", border="#2C3229", borderStrong="#40473C", g1="#1D281E", g2="#233325", g3="#141713")),
 "Indigo": dict(
  light=dict(bg="#F5F6FB", surface="#FFFFFF", tonal="#EAEBF4", text="#191B28", text2="#555870", muted="#82869E",
    primary="#434A8B", onPrimary="#FFFFFF", pc="#E0E2FA", onPc="#171B42", secondary="#2E7370", sc="#D7EFEF", onSc="#0E2E2C",
    accent="#9E5277", ac="#F9E2EE", border="#E1E3F0", borderStrong="#C6C9DE", g1="#ECEEFB", g2="#E0E3F8", g3="#F5F6FB"),
  dark=dict(bg="#11121C", surface="#191B29", tonal="#232638", text="#EEEFF8", text2="#A9ADC6", muted="#757A96",
    primary="#9FA6F2", onPrimary="#161A45", pc="#2D3366", onPc="#E2E4FF", secondary="#74C7C3", sc="#1B4240", onSc="#D4F5F3",
    accent="#E08AB5", ac="#4A2337", border="#282B40", borderStrong="#3B3F5C", g1="#191C33", g2="#212542", g3="#11121C")),
 "Sienna": dict(
  light=dict(bg="#FAF6F2", surface="#FFFFFF", tonal="#F2EAE3", text="#261D1A", text2="#665650", muted="#94827B",
    primary="#8F4933", onPrimary="#FFFFFF", pc="#FADFD6", onPc="#36140A", secondary="#3F6658", sc="#D9EBE4", onSc="#112920",
    accent="#B36A2E", ac="#FBE8D5", border="#EAE0D8", borderStrong="#D4C5B9", g1="#FBF0EB", g2="#F7E2D9", g3="#FAF6F2"),
  dark=dict(bg="#171210", surface="#221B18", tonal="#2E2420", text="#F5ECE8", text2="#BDAE97", muted="#8C7B74",
    primary="#E89980", onPrimary="#38140A", pc="#54271A", onPc="#FCDFD6", secondary="#85BFA9", sc="#1F3D32", onSc="#D7F2E8",
    accent="#E6A96E", ac="#472E14", border="#332824", borderStrong="#4A3A34", g1="#291B17", g2="#36221C", g3="#171210")),
}

def items(c, mode, other):
    container = mix(c["bg"], c["tonal"], 0.5)
    err = ("#A8473A", "#FFFFFF", "#F6E1DC", "#4A1A12") if mode == "light" else ("#F2B8AE", "#4A1A12", "#4A2018", "#FFDAD2")
    rows = [
        ("colorPrimary", c["primary"]), ("colorOnPrimary", c["onPrimary"]),
        ("colorPrimaryContainer", c["pc"]), ("colorOnPrimaryContainer", c["onPc"]),
        ("colorPrimaryInverse", other["primary"]),
        ("colorSecondary", c["secondary"]), ("colorOnSecondary", c["onPrimary"] if mode == "dark" else "#FFFFFF"),
        ("colorSecondaryContainer", c["sc"]), ("colorOnSecondaryContainer", c["onSc"]),
        ("colorTertiary", c["accent"]), ("colorOnTertiary", "#FFFFFF" if mode == "light" else c["bg"]),
        ("colorTertiaryContainer", c["ac"]), ("colorOnTertiaryContainer", c["text"]),
        ("android:colorBackground", c["bg"]), ("colorOnBackground", c["text"]),
        ("colorSurface", c["surface"]), ("colorOnSurface", c["text"]),
        ("colorSurfaceVariant", c["tonal"]), ("colorOnSurfaceVariant", c["text2"]),
        ("colorSurfaceContainerLowest", c["surface"]), ("colorSurfaceContainerLow", container),
        ("colorSurfaceContainer", container), ("colorSurfaceContainerHigh", container),
        ("colorSurfaceContainerHighest", c["tonal"]),
        ("colorSurfaceBright", c["surface"]), ("colorSurfaceDim", c["tonal"]),
        ("colorOutline", c["borderStrong"]), ("colorOutlineVariant", c["border"]),
        ("colorError", err[0]), ("colorOnError", err[1]), ("colorErrorContainer", err[2]), ("colorOnErrorContainer", err[3]),
        ("giAccent", c["accent"]), ("giAccentContainer", c["ac"]), ("giTextMuted", c["muted"]),
        ("giAlertTop", c["g1"]), ("giAlertMid", c["g2"]), ("giAlertBot", c["g3"]), ("giGroundingBg", c["g1"]),
        ("giChipBg", container),
        ("android:navigationBarColor", c["surface"]),
    ]
    return "\n".join(f'        <item name="{k}">{v}</item>' for k, v in rows)

root = os.path.join(os.path.dirname(__file__), "..", "app", "src", "main", "res")
for mode, folder in (("light", "values"), ("dark", "values-night")):
    out = ['<?xml version="1.0" encoding="utf-8"?>',
           f'<!-- GENERATED by tools/gen_palettes.py ({mode}). Edit the script, not this file. -->',
           '<resources>']
    other = "dark" if mode == "light" else "light"
    for name, p in P.items():
        out.append(f'    <style name="ThemeOverlay.GoodIntentions.Palette.{name}" parent="">')
        out.append(items(p[mode], mode, p[other]))
        out.append('    </style>')
    out.append('    <!-- Default palette baked into the base theme (used before an overlay applies) -->')
    out.append('    <style name="Base.Theme.GoodIntentions.Colors" parent="Theme.Material3.DayNight.NoActionBar">')
    out.append(items(P["Eucalyptus"][mode], mode, P["Eucalyptus"][other]))
    out.append('    </style>')
    out.append('</resources>')
    open(os.path.join(root, folder, "palettes.xml"), "w").write("\n".join(out) + "\n")
print("ok")
