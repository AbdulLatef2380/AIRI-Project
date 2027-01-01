# المرحلة 3: عميل MCP (1 يناير 2027)

## في الكود (لم يُجمَّع ولم يُختبر)
- 2026-07-28: فحص `server/discover`، وطلبات بلا جلسة مع `_meta` وترويسات `Mcp-Method` و`Mcp-Name` و`Mcp-Param-*`.
- الخوادم القديمة: رجوع إلى `initialize`.
- رفض العودة بلا `iss` عندما يعلن الخادم دعمه.
- CIMD عند توفره، وإلا DCR مع `application_type=native`.

## غير مدعوم
`input_required` (MRTR)، و`subscriptions/listen`، والتسجيل المسبق، وإعادة المحاولة بعد `HeaderMismatch`،
وخادم تفويض على نطاق غير نطاق خادم MCP.

## تفعيل CIMD (اختياري)
استضف هذا الملف على نطاقك، واجعل `client_id` مطابقاً لرابطه حرفياً:

    {
      "client_id": "https://<host>/oauth/client-metadata.json",
      "client_name": "AIRI",
      "redirect_uris": ["https://<host>/oauth/callback", "airi://oauth/callback"],
      "grant_types": ["authorization_code", "refresh_token"],
      "response_types": ["code"],
      "token_endpoint_auth_method": "none"
    }

ثم ابنِ بـ `-PmcpClientMetadataUrl=<الرابط>` و`-PoauthAppLinkHost=<host>`.

## المرحلة 2 (GitHub App): لم تُنفذ
الخادم (`functions/github-app.js`) موجود، لكن التطبيق يستخدم `NotConfiguredGithubBrokerClient`،
فلا يوجد عميل فعلي يتصل به.
