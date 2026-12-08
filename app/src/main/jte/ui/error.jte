@param String heading
@param int statusCode
@param String accountName = ""
<!doctype html><html lang="en" data-theme="light"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width, initial-scale=1"><title>Zalava — ${heading}</title>@template.ui.themeBoot()<link rel="stylesheet" href="/zalava-tokens.css">
<link rel="stylesheet" href="/zalava-ui.css">
<script src="/zalava-ui.js" defer></script></head>
<body class="zalava-auth"><main class="auth-layout">
<section class="auth-introduction"><a class="auth-brand" href="/chat"><span class="zalava-brand-mark" aria-hidden="true"><svg viewBox="0 0 16 16" width="14" height="14" fill="none" stroke="currentColor" stroke-width="2.2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><path d="M3.5 3.5h9l-9 9h9"/></svg></span>Zalava</a><p class="auth-eyebrow">Your workspace</p><h1>${heading}</h1><p>The page may be unavailable, or the action may require different access. Your private content stays protected.</p></section>
<section class="auth-card"><h2>Choose where to go next</h2><p>You can return to Chat, or sign in with your workspace account.</p><p class="auth-help">Error ${statusCode}</p>@if(!accountName.isBlank())<p class="zalava-account-identity">Signed in as <strong>${accountName}</strong></p>@endif<a class="auth-recovery" href="/chat">Return to Chat</a><a class="auth-recovery auth-secondary" href="/login">Sign in</a></section>
</main></body></html>
