@import org.springframework.security.web.csrf.CsrfToken
@import org.zalava.web.ui.navigation.NavigationModel
@param String error
@param CsrfToken csrf
@param boolean required = true
@param String loginName = ""
@param NavigationModel navigation
<!doctype html><html lang="en" data-theme="light"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width, initial-scale=1">
<title>Change Zalava password</title><link rel="stylesheet" href="/css/vendor/bulma-1.0.4.min.css">@template.ui.themeBoot()<link rel="stylesheet" href="/zalava-tokens.css">
<link rel="stylesheet" href="/zalava-ui.css">
<script src="/zalava-ui.js" defer></script></head>
<body class="${required ? "zalava-auth" : ""}">
@if(!required)@template.ui.navigation(items = navigation.items(), activePage = "account", csrfName = navigation.csrfParameter(), csrfValue = navigation.csrfToken(), accountName = navigation.accountName())@endif
<main class="auth-layout">
<section class="auth-introduction"><span class="auth-brand"><span class="zalava-brand-mark" aria-hidden="true"><svg viewBox="0 0 16 16" width="14" height="14" fill="none" stroke="currentColor" stroke-width="2.2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><path d="M3.5 3.5h9l-9 9h9"/></svg></span>Zalava</span>
<p class="auth-eyebrow">Your workspace account</p><h1>Make your account yours.</h1><p>${required ? "Choose a new password before continuing to your workspace." : "Manage the password for your workspace account."}</p></section>
<section class="auth-card" aria-labelledby="password-heading"><h2 id="password-heading">Change password</h2><p>${required ? "Your current password is temporary or has been reset. Choose at least 12 characters." : "Choose a unique password with at least 12 characters."}</p><p class="auth-help">Account: ${loginName}</p>
@if(error != null)<p class="auth-alert" role="alert">${error}. Check your current password and use at least 12 characters for the new password.</p>@endif
<form method="post" action="/account/password"><input type="hidden" name="${csrf.getParameterName()}" value="${csrf.getToken()}">
<label for="current-password">Current password</label><input id="current-password" type="password" name="currentPassword" autocomplete="current-password" required>
<label for="new-password">New password</label><input id="new-password" data-password-original type="password" name="replacementPassword" autocomplete="new-password" required minlength="12" aria-describedby="password-help">
<label for="confirm-password">Confirm new password</label><input id="confirm-password" data-password-confirmation type="password" name="passwordConfirmation" autocomplete="new-password" required minlength="12">
<p id="password-help" class="auth-help">Use a unique password with at least 12 characters.</p><button type="submit">Change password</button></form>
<form method="post" action="/logout"><input type="hidden" name="${csrf.getParameterName()}" value="${csrf.getToken()}"><button class="auth-secondary" type="submit">Sign out</button></form>@if(!required)<a class="auth-recovery auth-secondary" href="/chat">Return to Chat</a>@endif</section>
</main></body></html>
