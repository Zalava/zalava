@import org.zalava.web.ui.navigation.NavigationModel
@param String subject
@param String message = null
@param String error = null
@param NavigationModel navigation
<!doctype html><html lang="en" data-theme="light"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width, initial-scale=1"><title>Permissions · Zalava</title><link rel="stylesheet" href="/zalava-chat/assets/zalava-chat.css"><link rel="stylesheet" href="/css/vendor/bulma-1.0.4.min.css">@template.ui.themeBoot()<link rel="stylesheet" href="/zalava-tokens.css"><link rel="stylesheet" href="/zalava-ui.css"><script src="/zalava-ui.js" defer></script></head><body>
@template.ui.navigation(items = navigation.items(), activePage = "settings", csrfName = navigation.csrfParameter(), csrfValue = navigation.csrfToken(), accountName = navigation.accountName())
<main class="section"><div class="container settings-layout">@template.ui.settingsSections(current = "account-permissions")<div class="settings-content accounts-layout">
<header class="accounts-page-header"><h1 class="title is-3 mb-1">Permissions</h1><p class="has-text-grey is-size-7">Choose a role or person to manage their app access, tool access and Chat confirmations together. Tool access decides whether a tool can be used; confirmation decides whether an allowed Chat action asks first; app access includes the actions and data on that page.</p></header>
@if(message != null)<p class="notification is-success is-light" role="status">${message}</p>@endif
@if(error != null)<p class="notification is-danger is-light" role="alert">${error}</p>@endif
<div id="zalava-surface-root" data-zalava-surface-mount="true" data-surface-kind="role-permissions" data-module-id="" data-subject="${subject}" data-in-page="true">
<p class="zalava-surface-loading" role="status">Loading permissions…</p>
</div>
</div></div></main>
<script type="module" src="/zalava-chat/assets/zalava-chat.js"></script>
</body></html>
