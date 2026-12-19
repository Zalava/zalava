@import java.time.Instant
@import org.zalava.web.ui.navigation.NavigationModel
@import org.zalava.web.ui.SettingsController.SettingsModel
@import org.springframework.security.web.csrf.CsrfToken
@import java.util.List
@import java.util.Map
@import org.zalava.assistant.models.configuration.domain.ChatProviderCatalog.Provider
@import org.zalava.assistant.models.configuration.application.ModelProviderConfiguration.Display
@import org.zalava.modules.runtime.application.port.in.ManagedZalavaRestart
@param List<Provider> providers
@param Display providerSettings
@param SettingsModel model
@param ManagedZalavaRestart.Status restart
@param String section
@param String settingsMessage
@param String settingsError
@param String channelLinkCode
@param Instant channelLinkExpiresAt
@param CsrfToken csrf
@param Map<String, String> providerValues = Map.of()
@param Map<String, String> providerFieldErrors = Map.of()
@param String submittedInstructions = null
@param NavigationModel navigation
<!doctype html><html lang="en" data-theme="light"><head>
<meta charset="utf-8"><meta name="viewport" content="width=device-width, initial-scale=1"><title>Zalava Settings</title>
<link rel="stylesheet" href="/css/vendor/bulma-1.0.4.min.css">@template.ui.themeBoot()<link rel="stylesheet" href="/zalava-tokens.css">
<link rel="stylesheet" href="/zalava-ui.css">
<script src="/zalava-ui.js" defer></script>
</head><body>
@template.ui.navigation(items = navigation.items(), activePage = "settings", csrfName = navigation.csrfParameter(), csrfValue = navigation.csrfToken(), accountName = navigation.accountName())
<main class="section"><div class="container">
<header class="settings-heading mb-5"><p class="has-text-primary has-text-weight-bold is-uppercase is-size-7 mb-2">Default workspace</p>
<h1 class="title is-2 mb-3">Settings</h1><p class="subtitle is-5 has-text-grey">Shape your assistant and configure your workspace.</p></header>
@if(settingsMessage != null)<div class="message is-success" role="status"><div class="message-body">${settingsMessage}</div></div>@endif
@if(settingsError != null)<div class="message is-danger" role="alert" tabindex="-1" data-error-summary><div class="message-body">${settingsError}</div></div>@endif
<div class="settings-layout">
@template.ui.settingsSections(current = section)<div class="settings-content">
@if(section.equals("assistant"))
<section class="box settings-card mb-5" aria-labelledby="language-heading">
<div class="settings-actions mb-3"><h2 id="language-heading" class="title is-4 mb-0">Primary language</h2><span class="tag is-light">${model.languageCustomized() ? "Custom (" + model.language() + ")" : "Default (" + model.language() + ")"}</span></div>
<p class="has-text-grey mb-4">Zalava starts in English when no language is configured. Choose your installation language for voice recognition, spoken replies, and default answers.</p>
<form method="post" action="/settings/language"><input type="hidden" name="${csrf.getParameterName()}" value="${csrf.getToken()}">
<div class="field"><label class="label" for="primary-language">Workspace language</label>
<div class="settings-actions"><div class="select"><select id="primary-language" name="language">
@for(var choice : model.languageChoices())<option value="${choice.code()}" selected="${choice.code().equals(model.language())}">${choice.label()} (${choice.code()})</option>@endfor
@if(model.languageChoices().stream().noneMatch(c -> c.code().equals(model.language())))<option value="${model.language()}" selected>${model.language()}</option>@endif
</select></div><button class="button is-primary" type="submit">Save language</button></div></div></form></section>
<section class="box settings-card" aria-labelledby="instructions-heading">
<div class="settings-actions mb-3"><h2 id="instructions-heading" class="title is-4 mb-0">Workspace instructions</h2><span class="tag is-light">${model.instructionsCustomized() ? "Customized" : "Default"}</span></div>
<p class="has-text-grey mb-4">Guide how Zalava communicates, uses tools and carries out work. Changes apply to subsequent requests. System permissions and approvals always apply.</p>
<form method="post" action="/settings/instructions" id="instructions-form"><input type="hidden" name="${csrf.getParameterName()}" value="${csrf.getToken()}">
<div class="field"><label class="label" for="instructions">Instructions</label><textarea id="instructions" class="textarea settings-editor" name="instructions" required>${submittedInstructions != null ? submittedInstructions : model.instructions()}</textarea></div></form>
<div class="settings-actions mt-4"><button class="button is-primary" type="submit" form="instructions-form">Save instructions</button>
@template.ui.deleteConfirmation(action = "/settings/instructions/reset", item = "for workspace instructions", csrfName = csrf.getParameterName(), csrfValue = csrf.getToken(), consequence = "Your custom instructions will be replaced with the recommended defaults.", label = "Reset to defaults", actionLabel = "Reset instructions", deletion = false)</div>
<p class="help mt-3">Reset replaces your saved instructions with Zalava's recommended defaults.</p></section>
@elseif(section.equals("provider"))
<section class="box settings-card" aria-labelledby="provider-heading">
<div class="settings-actions mb-3"><h2 id="provider-heading" class="title is-4 mb-0">Model provider</h2>
@if(providerSettings.restartRequired())<span class="tag is-warning is-light">Restart required</span>@endif</div>
<p class="has-text-grey mb-4">Running provider: <strong>${providerSettings.runningLabel()}</strong>. Saved changes apply immediately to new requests.</p>
<form method="get" action="/settings" class="provider-selection" data-repeatable><input type="hidden" name="section" value="provider">
<div class="field"><label class="label" for="provider-choice">Provider</label><div class="select is-fullwidth"><select id="provider-choice" name="provider">
@for(Provider choice : providers)<option value="${choice.id()}" selected="${choice.id().equals(providerSettings.provider().id())}">${choice.label()}</option>@endfor
</select></div></div><button class="button is-light" type="submit">Choose provider</button></form>
<hr><h3 class="title is-5">${providerSettings.provider().label()} configuration</h3>
<p class="has-text-grey mb-4">${providerSettings.provider().help()}</p>
<form method="post" action="/settings/provider" class="settings-provider-form"><input type="hidden" name="${csrf.getParameterName()}" value="${csrf.getToken()}"><input type="hidden" name="provider" value="${providerSettings.provider().id()}">
@for(var field : providerSettings.fields())
<div class="field"><label class="label" for="provider-${field.name()}">${field.label()} <span class="field-requirement">${field.required() ? "(required)" : "(optional)"}</span></label>
<div class="control"><input class="input" id="provider-${field.name()}" name="${field.name()}" type="${field.secret() ? "password" : "text"}" value="${field.secret() ? "" : providerValues.getOrDefault(field.name(), field.value())}" aria-invalid="${providerFieldErrors.containsKey(field.name()) ? "true" : null}" aria-describedby="provider-help-${field.name()}${providerFieldErrors.containsKey(field.name()) ? " provider-error-" + field.name() : ""}" required="${field.required() && !field.savedSecret()}" autocomplete="${field.secret() ? "new-password" : "off"}" maxlength="8192"></div>
@if(field.secret() && field.savedSecret())<label class="checkbox mt-2"><input type="checkbox" name="clear-${field.name()}" value="true"> Remove saved credential (provide a replacement if required)</label>@endif
<p class="help" id="provider-help-${field.name()}">${field.secret() ? (field.savedSecret() ? "A credential is saved. Leave blank to keep it, or enter a replacement." : "Stored privately; never shown after saving.") : field.required() ? "Required for this provider." : "Optional for this provider."}</p>
@if(providerFieldErrors.containsKey(field.name()))<p class="field-error" id="provider-error-${field.name()}">${providerFieldErrors.get(field.name())}</p>@endif
</div>
@endfor
<button class="button is-primary mt-3" type="submit">Save provider</button></form>
<p class="help mt-3">Saving applies the configuration; it does not verify that the provider can respond. Try a message in Chat.</p>
<details class="mt-5"><summary>Workspace location</summary><p class="mt-2 settings-path">${model.workspacePath()}</p></details>
</section>
@elseif(section.equals("modules"))
<section class="box settings-card" aria-labelledby="module-configuration-heading"><h2 id="module-configuration-heading" class="title is-4">Module configuration</h2><p class="has-text-grey mb-4">Each installed module owns its settings, including channel credentials.</p>
@if(model.moduleConfigurationHealth().isEmpty())<p>No loaded modules currently declare configuration.</p><a class="button is-light mt-4" href="/modules">Browse modules</a>
@else @for(var module : model.moduleConfigurationHealth())<div class="settings-default"><a href="/modules/${module.moduleId()}/configuration" data-configuration-health-link="${module.moduleId()}">${module.moduleId()}</a><span class="tag is-light">${module.status()}</span></div>@endfor @endif
</section>
@elseif(section.equals("channels"))
<section class="box settings-card" aria-labelledby="channel-links-heading"><h2 id="channel-links-heading" class="title is-4">Channel links</h2><p class="has-text-grey mb-4">Create a one-time code for your account, then send it through the channel you want to link. A username is never used as authority. Configure the channel in its module settings.</p>
@if(channelLinkCode != null)<article class="message is-success" role="status"><div class="message-body">Link code: <code>${channelLinkCode}</code><br>Expires: ${channelLinkExpiresAt.toString()}</div></article>@endif
@if(model.availableChannels().isEmpty())<p>No active channel modules are available. Install and configure a channel module first.</p><a class="button is-light mt-4" href="/modules">Open modules</a>
@else<form method="post" action="/settings/channel-links"><input type="hidden" name="${csrf.getParameterName()}" value="${csrf.getToken()}"><div class="field"><label class="label" for="channel-link-channel">Channel</label><div class="select"><select id="channel-link-channel" name="channel" required>@for(String channel : model.availableChannels())<option value="${channel}">${channel}</option>@endfor</select></div></div><button class="button is-primary" type="submit">Create link code</button></form>@endif
</section>
@elseif(section.equals("system"))
<section class="box settings-card" aria-labelledby="system-restart-heading">
<h2 id="system-restart-heading" class="title is-4">Restart Zalava</h2>
<p class="has-text-grey mb-3">Restarting briefly disconnects everyone. Sign in again when Zalava is ready.</p>
<p class="has-text-grey is-size-7 mb-3" role="status">${restart.message()}</p>
@if(restart.availability() == ManagedZalavaRestart.Availability.AVAILABLE)
<form method="post" action="/modules/restart"><input type="hidden" name="${csrf.getParameterName()}" value="${csrf.getToken()}"><input type="hidden" name="returnTo" value="settings"><button class="button is-light is-small" type="submit" data-action="restart-zalava" disabled="${restart.phase() == ManagedZalavaRestart.Phase.REQUESTED}">Restart Zalava</button></form>
@else
<p class="has-text-grey is-size-7">Use your local service manager to restart Zalava.</p>
@endif
</section>
@else
<section class="box settings-card"><h2 class="title is-4">Permissions & interface</h2><div class="settings-default"><div><p class="has-text-weight-semibold">Side-effecting tool calls</p><p class="has-text-grey">Require your approval before execution.</p></div><span class="tag is-success is-light">Protected</span></div><div class="settings-default"><div><p class="has-text-weight-semibold">Interface theme</p><p class="has-text-grey">Follow your system appearance or lock Light or Dark mode across Zalava.</p></div><div class="zalava-theme-switcher" role="group" aria-label="Interface theme"><button type="button" class="zalava-theme-option" data-theme-choice="system" aria-pressed="true">System</button><button type="button" class="zalava-theme-option" data-theme-choice="light" aria-pressed="false">Light</button><button type="button" class="zalava-theme-option" data-theme-choice="dark" aria-pressed="false">Dark</button></div></div><div class="settings-default"><div><p class="has-text-weight-semibold">Interface density</p><p class="has-text-grey">Compact controls on desktop pointers; larger touch-friendly targets on touchscreens and narrow viewports.</p></div><span class="tag is-light">Pointer-aware</span></div><a class="button is-light mt-4" href="/zalava/control">Open advanced settings</a></section>
@endif
</div></div></div></main></body></html>
