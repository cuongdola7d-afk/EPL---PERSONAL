package com.premierhub.push;

import com.premierhub.dbidle.MatchWindowSchedule;
import com.premierhub.live.LiveScoreService;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;

import static org.mockito.Mockito.mock;

/** The real push detector and sender for tests outside this package (push enabled, dry run, test-only keys). */
public final class PushIdleTestFactory {
    private PushIdleTestFactory() { }

    public record PushJobs(PushSender sender, PushEventDetector detector) { }

    /** The package-private class that schedules the push threads and the cleanup cron. */
    public static Class<?> schedulingClass() {
        return PushScheduling.class;
    }

    static PushSettings settings() {
        return new PushSettings(new MockEnvironment()
                .withProperty("premierhub.push.enabled", "true")
                .withProperty("premierhub.push.dry-run", "true")
                .withProperty("PREMIERHUB_PUSH_DEVICE_SECRET",
                        "ffeeddccbbaa99887766554433221100ffeeddccbbaa99887766554433221100")
                .withProperty("PREMIERHUB_PUSH_VAPID_PUBLIC_KEY",
                        "BDy_pO4nwWqtI5pLMijyEl0mj-CgvRiYodTpo1e9oYY31nOxQfnhWCLI_L2W__T7o-hTC3sihTVHt-pliqZe0eg")
                .withProperty("PREMIERHUB_PUSH_VAPID_PRIVATE_KEY", "4L2hFTR4wrj1x2jet6Wud4jbaiOOsW-0Sqpcgd11EJ0")
                .withProperty("PREMIERHUB_PUSH_VAPID_SUBJECT", "mailto:push-test@example.test"));
    }

    public static PushJobs jobs(JdbcTemplate jdbc, TransactionTemplate transactions, Clock clock,
                                MatchWindowSchedule schedule) {
        PushSettings settings = settings();
        PushRepository repository = new PushRepository(jdbc);
        PushQueueSignal queue = new PushQueueSignal();
        PushEvents events = new PushEvents(settings, repository, queue);
        PushMatchSource source = new PushMatchSource(jdbc,
                new StaticListableBeanFactory().getBeanProvider(LiveScoreService.class));
        PushSender sender = new PushSender(settings, repository, new PushEndpointPolicy(), mock(PushTransport.class),
                transactions, clock, queue, schedule);
        PushEventDetector detector = new PushEventDetector(settings, repository, events, source,
                mock(PushRatingCheck.class), transactions, clock, schedule);
        return new PushJobs(sender, detector);
    }
}
