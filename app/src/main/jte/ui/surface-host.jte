@import org.zalava.web.ui.navigation.NavigationModel
@param NavigationModel navigation
@param String pageTitle
@param String activePage
@param String surfaceKind
@param String moduleId
@param String fallbackUrl
@param String fallbackLabel

<!doctype html>
<html lang="en" data-theme="light">
<head>
    <meta charset="utf-8">
    <meta name="viewport" content="width=device-width, initial-scale=1">
    <title>${pageTitle}</title>
    <link rel="stylesheet" href="/css/vendor/bulma-1.0.4.min.css">
    @template.ui.themeBoot()<link rel="stylesheet" href="/zalava-tokens.css">
    <link rel="stylesheet" href="/zalava-ui.css">
    <script src="/zalava-ui.js" defer></script>
    <link rel="stylesheet" href="/zalava-chat/assets/zalava-chat.css">
</head>
<body>
@template.ui.navigation(items = navigation.items(), activePage = activePage, csrfName = navigation.csrfParameter(), csrfValue = navigation.csrfToken(), accountName = navigation.accountName())

<main class="zalava-direct-surface-page" aria-label="${pageTitle}">
    <header class="zalava-direct-surface-header">
        <a class="zalava-surface-fallback-top" href="${fallbackUrl}">${fallbackLabel}</a>
    </header>
    <div id="zalava-surface-root" data-zalava-surface-mount="true" data-surface-kind="${surfaceKind}" data-module-id="${moduleId}">
        <p class="zalava-surface-loading" role="status">Loading management surface…</p>
    </div>
</main>

<script type="module" src="/zalava-chat/assets/zalava-chat.js"></script>
</body>
</html>
