@import org.zalava.web.ui.navigation.NavigationModel
@import org.zalava.tasks.application.port.in.ActorJobEvidenceQueries.Snapshot
@import org.zalava.web.ui.JobsController.JobGroup
@import org.zalava.web.ui.JobsController.JobsModel

@param JobsModel model
@param NavigationModel navigation
@param Snapshot evidence

<!doctype html>
<html lang="en" data-theme="light">
<head>
    <meta charset="utf-8">
    <meta name="viewport" content="width=device-width, initial-scale=1">
 <title>Zalava Tasks</title>
    <link rel="stylesheet" href="/css/vendor/bulma-1.0.4.min.css">
    @template.ui.themeBoot()<link rel="stylesheet" href="/zalava-tokens.css">
<link rel="stylesheet" href="/zalava-ui.css">
<script src="/zalava-ui.js" defer></script>
</head>
<body>
@template.ui.navigation(items = navigation.items(), activePage = "jobs", csrfName = navigation.csrfParameter(), csrfValue = navigation.csrfToken(), accountName = navigation.accountName())

<main class="section">
    <div class="container">
        <header class="jobs-heading mb-6">
            <p class="has-text-primary has-text-weight-bold is-uppercase is-size-7 mb-2">Default workspace</p>
            <h1 class="title is-2 mb-3">Tasks</h1>
            <p class="subtitle is-5 has-text-grey">
                Persisted work grouped by its current Zalava task status.
            </p>
        </header>

        @if(model.totalJobs() == 0)
            <section class="box jobs-empty">
                <div class="zalava-empty-inline">
                    <h2 class="title is-5 mb-1">No tasks have been created yet.</h2>
                    <p class="has-text-grey is-size-7">Start in Chat to create work for Zalava.</p>
                    <a class="button is-primary is-light mt-3" href="/chat">Open Chat</a>
                </div>
            </section>
        @else
            <div class="jobs-groups">
                @for(JobGroup group : model.groups())
                    <section class="box jobs-group" data-group="${group.key()}" data-count="${group.jobs().size()}">
                        <div class="level is-mobile mb-3">
                            <div class="level-left">
                                <h2 class="title is-4 mb-0">${group.title()}</h2>
                            </div>
                            <div class="level-right">
                                <span class="tag is-rounded ${group.statusClass()}">${group.jobs().size()}</span>
                            </div>
                        </div>

                        @if(group.jobs().isEmpty())
                            <p class="has-text-grey is-size-7">No ${group.title().toLowerCase()} tasks.</p>
                        @else
                            <div class="job-list">
                                @for(var job : group.jobs())
                                    <article class="job-entry">
                                        <div class="job-copy">
                                            <div class="item-heading">
                                                <h3 class="has-text-weight-semibold mb-1"><a class="job-link" href="${job.url()}">${job.name()}</a></h3>
                                                <span class="tag ${group.statusClass()}">${group.title()}</span>
                                            </div>
                                            <p class="has-text-grey is-size-7 job-meta-time">Created ${job.createdAt()}</p>
                                            @if(job.description() != null && !job.description().isBlank())
                                                <p class="job-description mt-1">${job.description()}</p>
                                            @endif
                                        </div>
                                    </article>
                                @endfor
                            </div>
                        @endif
                    </section>
                @endfor
            </div>
        @endif
    </div>
@template.ui.jobEvidence(evidence = evidence)
</main>
</body>
</html>
