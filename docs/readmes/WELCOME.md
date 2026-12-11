# Welcome — first install only (171)
1. "No messages yet" removed everywhere (170). Harlem correction: welcome is one-time
   first install, tells what she can offer.
2. Harlem-style card under banner: Welcome to Powers, offer rows (real chat NovaPhone whole;
   PC Powers paired Droid stays paired; terminal nova-powers Hermes full page; live steps
   right panel phone+PC; settings keep-list; Linux fallback), Start button.
3. Persisted flag `novaWelcomeSeen` localStorage: Start / first message / first stream sets
   it, never again. New-chat greeting recreations removed; empty chat shows nothing after.
4. Existing installs updating seed seen (session/paired/PC host present) — not first install.
5. Named plain: flag is WebView localStorage; no native bridge method exists for it yet.
