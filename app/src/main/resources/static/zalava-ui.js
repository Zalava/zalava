/* Shared native-form feedback, navigation and accessible disclosure cancellation. */
(() => {
  const pendingForms = new Map();
  document.addEventListener('submit', event => {
    const form = event.target;
    if (event.defaultPrevented || !(form instanceof HTMLFormElement) || form.hasAttribute('data-repeatable')) return;
    if (pendingForms.has(form)) { event.preventDefault(); return; }
    if (!form.checkValidity()) return;
    const submitter = event.submitter;
    if (submitter && submitter.name) {
      const value = document.createElement('input');
      value.type = 'hidden'; value.name = submitter.name; value.value = submitter.value;
      value.dataset.pendingSubmitter = 'true'; form.appendChild(value);
    }
    const buttons = Array.from(form.elements).filter(el => ['submit', 'image'].includes(el.type));
    pendingForms.set(form, buttons.map(el => ({el, disabled: el.disabled, html: el.innerHTML, value: el.value})));
    buttons.forEach(button => {
      button.disabled = true; button.setAttribute('aria-disabled', 'true'); button.dataset.pending = 'true';
      if (button.tagName === 'BUTTON') button.textContent = 'Working…';
    });
    form.setAttribute('aria-busy', 'true');
    const status = document.createElement('p');
    status.className = 'zalava-action-status'; status.setAttribute('role', 'status');
    status.dataset.actionStatus = 'true'; status.textContent = 'Zalava is working on your request.';
    form.appendChild(status);
  });
  window.addEventListener('pageshow', () => {
    pendingForms.forEach((buttons, form) => {
      buttons.forEach(({el, disabled, html, value}) => {
        el.disabled = disabled; el.removeAttribute('aria-disabled'); delete el.dataset.pending;
        if (el.tagName === 'BUTTON') el.innerHTML = html; else el.value = value;
      });
      form.removeAttribute('aria-busy');
      form.querySelectorAll('[data-action-status], [data-pending-submitter]').forEach(el => el.remove());
    });
    pendingForms.clear();
  });
  document.addEventListener('click', event => {
    const cancel = event.target.closest('[data-cancel-confirmation]');
    if (!cancel) return;
    const details = cancel.closest('details'); details.open = false; details.querySelector('summary').focus();
  });
  const burger = document.querySelector('.navbar-burger');
  const menu = document.getElementById('zalava-product-navigation');
  if (burger && menu) {
    let previousFocus;
    const backdrop = document.createElement('div');
    backdrop.className = 'zalava-nav-backdrop';
    backdrop.setAttribute('aria-hidden', 'true');
    menu.parentNode.insertBefore(backdrop, menu);
    const setMainInert = (inert) => {
      document.querySelectorAll('body > main, body > #root, body > .advanced-destinations').forEach(el => {
        el.inert = inert;
      });
    };
    const close = () => {
      menu.classList.remove('is-active');
      burger.classList.remove('is-active');
      backdrop.classList.remove('is-active');
      burger.setAttribute('aria-expanded', 'false');
      setMainInert(false);
      previousFocus?.focus();
    };
    burger.addEventListener('click', () => {
      if (menu.classList.contains('is-active')) return close();
      previousFocus = document.activeElement;
      menu.classList.add('is-active');
      burger.classList.add('is-active');
      backdrop.classList.add('is-active');
      burger.setAttribute('aria-expanded', 'true');
      setMainInert(true);
    });
    backdrop.addEventListener('click', close);
    menu.querySelector('.zalava-navigation-close')?.addEventListener('click', close);
    menu.querySelectorAll('a').forEach(link => link.addEventListener('click', close));
    document.addEventListener('keydown', event => { if (event.key === 'Escape' && menu.classList.contains('is-active')) close(); });
  }
  document.querySelector('[data-error-summary]')?.focus();
})();

/* File selection and confirmation feedback also survive back/forward restore. */
(() => {
  const file = document.getElementById('knowledge-file');
  const submit = file?.form.querySelector('[data-file-submit]');
  const hint = file?.form.querySelector('[data-file-hint]');
  const update = () => {
    if (!submit) return;
    submit.disabled = !file.files.length;
    hint.textContent = file.files.length ? 'Ready to upload: ' + file.files[0].name : 'Select a file to upload.';
  };
  file?.addEventListener('change', update);
  window.addEventListener('pageshow', update);
  update();
  document.querySelectorAll('[data-password-confirmation]').forEach(input => {
    const original = input.form.querySelector('[data-password-original]');
    const validate = () => input.setCustomValidity(input.value === original.value ? '' : 'Passwords do not match.');
    input.addEventListener('input', validate);
    original.addEventListener('input', validate);
  });
})();

// Keep machine-readable timestamps while displaying the user's local date and time.
document.querySelectorAll('time[data-local-time]').forEach(element => {
  const value = new Date(element.dateTime);
  if (!Number.isNaN(value.getTime())) element.textContent = new Intl.DateTimeFormat(undefined, {dateStyle:'medium', timeStyle:'short'}).format(value);
});

// Filter the already-authorized permissions without hiding them when JavaScript is unavailable.
(() => {
  const input = document.querySelector('[data-permission-filter]');
  const container = document.querySelector('[data-permission-filter-container]');
  const status = document.querySelector('[data-permission-filter-status]');
  if (!input || !container || !status) return;
  const rows = Array.from(document.querySelectorAll('[data-permission-app], [data-permission-tool]'));
  const update = () => {
    const query = input.value.trim().toLocaleLowerCase();
    let count = 0;
    rows.forEach(row => {
      const moduleName = row.closest('[data-permission-module]')?.querySelector('h2')?.textContent || '';
      const matches = !query || row.textContent.toLocaleLowerCase().includes(query) || moduleName.toLocaleLowerCase().includes(query);
      row.hidden = !matches;
      row.style.display = matches ? '' : 'none';
      if (matches) count++;
    });
    document.querySelectorAll('[data-permission-module]').forEach(group => { group.hidden = !Array.from(group.querySelectorAll('[data-permission-app], [data-permission-tool]')).some(row => !row.hidden); });
    status.textContent = query ? `${count} matching ${count === 1 ? 'app or tool' : 'apps or tools'}.` : '';
  };
  container.hidden = false;
  input.addEventListener('input', update);
  update();
})();

// Warn before leaving a permissions batch with unsaved selections.
(() => {
  const form = document.querySelector('.permissions-matrix');
  const status = document.querySelector('[data-permission-save-status]');
  if (!form || !status) return;
  let submitting = false;
  const changed = () => Array.from(form.querySelectorAll('select[name^="p."]')).some(select => {
    const before = Array.from(form.querySelectorAll('input[type="hidden"]')).find(input => input.name === `before.${select.name}`);
    return before && before.value !== select.value;
  });
  status.textContent = changed() ? 'Unsaved changes' : '';
  form.addEventListener('change', () => { status.textContent = changed() ? 'Unsaved changes' : ''; });
  form.addEventListener('submit', () => { submitting = true; status.textContent = 'Saving…'; });
  window.addEventListener('beforeunload', event => { if (!submitting && changed()) event.preventDefault(); });
})();

/* Light / Dark / System theme switcher and collapsible desktop navigation rail. */
(() => {
  const THEME_KEY = 'zalava.theme';
  const RAIL_KEY = 'zalava.nav.collapsed';
  const media = window.matchMedia ? window.matchMedia('(prefers-color-scheme: dark)') : null;

  const currentPreference = () => {
    try { return localStorage.getItem(THEME_KEY) || 'system'; } catch { return 'system'; }
  };

  const resolveTheme = (pref) => {
    if (pref === 'dark' || pref === 'light') return pref;
    return media && media.matches ? 'dark' : 'light';
  };

  const syncThemeUi = (pref, resolved) => {
    document.documentElement.dataset.theme = resolved;
    document.documentElement.dataset.themePref = pref;
    document.querySelectorAll('[data-theme-choice]').forEach(btn => {
      const active = btn.dataset.themeChoice === pref;
      btn.setAttribute('aria-pressed', active ? 'true' : 'false');
      btn.classList.toggle('is-active', active);
    });
    document.querySelectorAll('[data-theme-toggle]').forEach(btn => {
      const actionLabel = resolved === 'dark' ? 'Light mode' : 'Dark mode';
      btn.removeAttribute('aria-label');
      btn.title = actionLabel;
      btn.dataset.railTip = actionLabel;
      const label = btn.querySelector('[data-theme-toggle-label]');
      if (label) label.textContent = actionLabel;
    });
  };

  const applyTheme = (pref) => {
    try { localStorage.setItem(THEME_KEY, pref); } catch { /* Storage is optional. */ }
    document.documentElement.classList.add('zalava-theme-switching');
    syncThemeUi(pref, resolveTheme(pref));
    void document.documentElement.offsetHeight;
    document.documentElement.classList.remove('zalava-theme-switching');
  };

  syncThemeUi(currentPreference(), resolveTheme(currentPreference()));

  document.addEventListener('click', event => {
    const choice = event.target.closest('[data-theme-choice]');
    if (choice) { applyTheme(choice.dataset.themeChoice); return; }
    const toggle = event.target.closest('[data-theme-toggle]');
    if (toggle) {
      const resolved = resolveTheme(currentPreference());
      applyTheme(resolved === 'dark' ? 'light' : 'dark');
    }
  });

  if (media && media.addEventListener) {
    media.addEventListener('change', () => {
      if (currentPreference() === 'system') syncThemeUi('system', resolveTheme('system'));
    });
  }

  const syncRailUi = (collapsed) => {
    if (collapsed) {
      document.documentElement.dataset.navCollapsed = 'true';
    } else {
      delete document.documentElement.dataset.navCollapsed;
    }
    document.querySelectorAll('[data-nav-collapse]').forEach(btn => {
      btn.setAttribute('aria-expanded', collapsed ? 'false' : 'true');
      btn.setAttribute('aria-label', collapsed ? 'Expand sidebar' : 'Collapse sidebar');
      btn.title = collapsed ? 'Expand sidebar' : 'Collapse sidebar';
    });
  };

  let collapsed = false;
  try { collapsed = localStorage.getItem(RAIL_KEY) === 'true'; } catch { collapsed = false; }
  syncRailUi(collapsed);

  document.addEventListener('click', event => {
    const btn = event.target.closest('[data-nav-collapse]');
    if (!btn) return;
    collapsed = document.documentElement.dataset.navCollapsed !== 'true';
    try { localStorage.setItem(RAIL_KEY, collapsed ? 'true' : 'false'); } catch { /* Storage is optional. */ }
    syncRailUi(collapsed);
  });
})();
