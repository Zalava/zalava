@import org.zalava.web.ui.navigation.NavigationModel
@import org.zalava.web.ui.ZalavaControlUiController.ZalavaControlUiModel

@param ZalavaControlUiModel model
@param boolean metricsEnabled
@param NavigationModel navigation

<!doctype html>
<html lang="en">
<head>
    <meta charset="utf-8">
    <meta name="viewport" content="width=device-width, initial-scale=1">
    <title>Zalava Advanced Settings</title>
    <link href="/css/vendor/bootstrap-5.3.8.min.css" rel="stylesheet">
    @template.ui.themeBoot()<link rel="stylesheet" href="/zalava-tokens.css">
<link rel="stylesheet" href="/zalava-ui.css">
<script src="/zalava-ui.js" defer></script>
    <link rel="stylesheet" href="/zalava-control.css">
    <script src="/css/vendor/htmx-2.0.4.min.js" defer></script>
    <script>
        document.addEventListener("htmx:configRequest", function (event) {
            var token = document.cookie.match("(?:^|; )XSRF-TOKEN=([^;]*)");
            if (token) event.detail.headers["X-XSRF-TOKEN"] = decodeURIComponent(token[1]);
        });
    </script>
    <script src="/css/vendor/bootstrap-5.3.8.bundle.min.js" defer></script>
</head>
<body class="zalava-advanced">
    @template.ui.navigation(items = navigation.items(), activePage = "advanced", csrfName = navigation.csrfParameter(), csrfValue = navigation.csrfToken(), accountName = navigation.accountName())

  @if(metricsEnabled)<div class="advanced-destinations px-4 pt-3"><a href="/zalava/control/metrics">Runtime metrics</a></div>@endif
  <main id="zalava-control" class="container-fluid px-4 py-4"
        hx-on::after-settle="this.querySelector('#approval-outcome')?.focus()">
        @template.zalava.control.workspace(model = model)
    </main>
</body>
</html>
