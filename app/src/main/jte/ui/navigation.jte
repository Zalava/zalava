@import java.util.List
@import org.zalava.web.ui.navigation.NavItem
@param List<NavItem> items
@param String activePage
@param String csrfName
@param String csrfValue
@param String accountName = ""

<nav class="navbar zalava-navbar" role="navigation" aria-label="Zalava navigation">
    <div class="container">
        <div class="navbar-brand">
            <a class="navbar-item zalava-brand" href="/chat" aria-label="Zalava Chat">
                <span class="zalava-brand-mark" aria-hidden="true"><svg viewBox="0 0 16 16" width="14" height="14" fill="none" stroke="currentColor" stroke-width="2.2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><path d="M3.5 3.5h9l-9 9h9"/></svg></span>
                <span class="zalava-brand-name">Zalava</span>
            </a>
            <button class="zalava-nav-collapse" type="button" data-nav-collapse aria-expanded="true" aria-label="Collapse sidebar" title="Collapse sidebar">
                <svg class="zalava-icon-collapse" width="15" height="15" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><rect width="18" height="18" x="3" y="3" rx="2"/><path d="M9 3v18"/><path d="m16 15-3-3 3-3"/></svg>
                <svg class="zalava-icon-expand" width="15" height="15" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><rect width="18" height="18" x="3" y="3" rx="2"/><path d="M9 3v18"/><path d="m14 9 3 3-3 3"/></svg>
            </button>
            <button class="navbar-burger" type="button" aria-label="Open navigation" aria-expanded="false"
                    aria-controls="zalava-product-navigation" data-target="zalava-product-navigation">
                <span aria-hidden="true"></span>
                <span aria-hidden="true"></span>
                <span aria-hidden="true"></span>
                <span aria-hidden="true"></span>
            </button>
        </div>

        <div id="zalava-product-navigation" class="navbar-menu" aria-label="Product destinations">
            <button class="zalava-navigation-close" type="button" aria-label="Close navigation">Close</button>
            <div class="navbar-start">
                @for(NavItem item : items)
                    @if(item.id().equals(activePage))
                    <a class="navbar-item is-active" aria-current="page" href="${item.href()}" title="${item.label()}" data-nav-id="${item.id()}" data-rail-tip="${item.label()}" data-nav-initial="${item.label().substring(0, 1)}">@template.ui.navIcon(id = item.id())<span class="zalava-nav-label">${item.label()}</span></a>
                    @else
                    <a class="navbar-item" href="${item.href()}" title="${item.label()}" data-nav-id="${item.id()}" data-rail-tip="${item.label()}" data-nav-initial="${item.label().substring(0, 1)}">@template.ui.navIcon(id = item.id())<span class="zalava-nav-label">${item.label()}</span></a>
                    @endif
                @endfor
            <div class="zalava-nav-footer">
            @if(!accountName.isBlank())<p class="zalava-account-identity">Signed in as <strong>${accountName}</strong></p>@endif
            <div class="zalava-nav-footer-actions">
                <button class="zalava-theme-toggle" type="button" data-theme-toggle data-rail-tip="Dark mode" title="Dark mode">
                    <svg class="zalava-icon-sun" width="15" height="15" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" aria-hidden="true"><circle cx="12" cy="12" r="4"/><path d="M12 2v2M12 20v2M4.93 4.93l1.41 1.41M17.66 17.66l1.41 1.41M2 12h2M20 12h2M6.34 17.66l-1.41 1.41M19.07 4.93l-1.41 1.41"/></svg>
                    <svg class="zalava-icon-moon" width="15" height="15" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" aria-hidden="true"><path d="M12 3a6 6 0 0 0 9 9 9 9 0 1 1-9-9Z"/></svg>
                    <span class="zalava-nav-footer-label" data-theme-toggle-label>Dark mode</span>
                </button>
                <form class="zalava-sign-out" method="post" action="/logout">
                    <input type="hidden" name="${csrfName}" value="${csrfValue}">
                    <button class="navbar-item zalava-sign-out-button" type="submit" data-rail-tip="Sign out" title="Sign out">
                        <svg class="zalava-nav-icon" width="15" height="15" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><path d="M9 21H5a2 2 0 0 1-2-2V5a2 2 0 0 1 2-2h4"/><polyline points="16 17 21 12 16 7"/><line x1="21" x2="9" y1="12" y2="12"/></svg>
                        <span class="zalava-nav-footer-label">Sign out</span>
                    </button>
                </form>
            </div>
            </div>
            </div>
        </div>
    </div>
</nav>
