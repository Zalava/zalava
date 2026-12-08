@import org.zalava.tasks.application.port.in.ActorJobEvidenceQueries.Snapshot
@param Snapshot evidence
<div class="container job-evidence" role="region" aria-label="Saved reports and upcoming work">
  <section class="box jobs-group" aria-labelledby="saved-reports-title">
    <div class="level is-mobile mb-2">
      <div class="level-left">
        <div>
          <h2 id="saved-reports-title" class="title is-4 mb-1">Saved task reports</h2>
          <p class="has-text-grey is-size-7">Saved task feedback, ordered by task creation.</p>
        </div>
      </div>
      <div class="level-right">
        <span class="tag is-rounded">${evidence.reports().size()}</span>
      </div>
    </div>
    @if(evidence.reports().isEmpty())
      <div class="zalava-empty-inline">
        <p class="has-text-grey is-size-7">No saved task reports.</p>
      </div>
    @else
      <ul class="job-list">
      @for(var report : evidence.reports())
        <li class="job-entry">
          <div class="job-copy">
            <h3 class="has-text-weight-semibold"><a class="job-link" href="/jobs/${report.reference().value()}">${report.name()}</a></h3>
            <p class="has-text-grey is-size-7 job-meta-time mt-1">Task created <time datetime="${report.createdAt().toString()}" data-local-time>${report.createdAt().toString()}</time> · ${report.status().name().replace('_', ' ')}</p>
          </div>
          <a class="button is-link is-light is-small" href="/jobs/${report.reference().value()}/artifacts/report">Download saved report</a>
        </li>
      @endfor
      </ul>
    @endif
  </section>
  <section class="box jobs-group" aria-labelledby="upcoming-jobs-title">
    <div class="level is-mobile mb-2">
      <div class="level-left">
        <div>
          <h2 id="upcoming-jobs-title" class="title is-4 mb-1">Upcoming scheduled tasks</h2>
          <p class="has-text-grey is-size-7">Due times come from the scheduler's saved records.</p>
        </div>
      </div>
      <div class="level-right">
        <span class="tag is-rounded">${evidence.upcoming().size()}</span>
      </div>
    </div>
    @if(evidence.schedulingUnavailable())
      <p class="notification is-warning is-light" role="alert">Scheduled work is unavailable. Reload to try again.</p>
    @elseif(evidence.upcoming().isEmpty())
      <div class="zalava-empty-inline">
        <p class="has-text-grey is-size-7">No upcoming scheduled tasks.</p>
      </div>
    @else
      <ul class="job-list">
      @for(var job : evidence.upcoming())
        <li class="job-entry"><div class="job-copy">
          <h3 class="has-text-weight-semibold"><a class="job-link" href="/jobs/${job.reference().value()}">${job.name()}</a></h3>
          <p class="has-text-grey is-size-7 job-meta-time mt-1">Scheduled for <time datetime="${job.scheduledAt().toString()}" data-local-time>${job.scheduledAt().toString()}</time></p>
        </div></li>
      @endfor
      </ul>
    @endif
  </section>
</div>
