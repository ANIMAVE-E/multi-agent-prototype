# RN v1.4.1 emulator proof (2026-12-29)
Actual APK in Android emulator (AOSP 28 x86_64, TCG software emulation, 720x1600@320dpi),
installed + launched + tapped through every section. Screenshots:
your_files/multi-agent-app/emu-shots/ (chat, chat-final, drawer, agents, settings,
monitor, mcp, guide, picker). A15/A30 images watchdog-loop under TCG (no /dev/kvm).
Deltas fixed vs v1.4.0: global oversize (~20%) -> web scale (title18/text13.5/muted12.5/
mono12.5, card r18 p14, pill h34, field h44 r14 dark); composer to web CSS (r16, pad9,
textarea44/14px, send34 purple/grey, shelf r12 inset); picker width264 compact rows;
drawer items h44/font14; Monitor bars+stats grid+verified text+delegation collision;
Settings provider real dropdown sheet (was Alert), highlight cards, funnel icon;
Guide spacing; status bar black; clip button feedback.
APK v1.4.1/code24, 59MB arm64+x86_64, package in.neotech.multiagent, cert bd152062…
same as v1.2.8, no WebView.
Gaps: voice STT/TTS UI only; attachment picker not wired (toast); delegation tool-loop
simplified; MCP execution in chat + Board claim not yet; OTA not published; keys re-enter.
Phone confirmation pending — not calling exact/perfect.
