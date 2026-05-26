package uk.co.matchboard.app.service;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Proxy;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Test;
import uk.co.matchboard.app.exception.InvalidJobException;
import uk.co.matchboard.app.functional.Result;
import uk.co.matchboard.app.model.job.CreateJob;
import uk.co.matchboard.app.model.job.CreateJobPart;
import uk.co.matchboard.app.model.job.Job;
import uk.co.matchboard.app.model.job.UpdateJob;

class JobServiceImplTest {

    @Test
    void createJobRejectsCallOffJobWithPartAllocatedFromCallOffStock() {
        AtomicBoolean databaseCalled = new AtomicBoolean(false);
        JobServiceImpl service = new JobServiceImpl(
                databaseService(databaseCalled),
                null,
                new RealtimeEventService(),
                null);

        Result<Job> result = service.createJob(new CreateJob(
                OffsetDateTime.now(),
                null,
                null,
                true,
                null,
                List.of(jobPartAllocatedFromCallOffStock())));

        assertCallOffDirectionRejected(result, databaseCalled);
    }

    @Test
    void updateJobRejectsCallOffJobWithPartAllocatedFromCallOffStock() {
        AtomicBoolean databaseCalled = new AtomicBoolean(false);
        JobServiceImpl service = new JobServiceImpl(
                databaseService(databaseCalled),
                null,
                new RealtimeEventService(),
                null);

        Result<Job> result = service.updateJob(new UpdateJob(
                123,
                OffsetDateTime.now(),
                null,
                null,
                true,
                null,
                List.of(jobPartAllocatedFromCallOffStock())));

        assertCallOffDirectionRejected(result, databaseCalled);
    }

    private static void assertCallOffDirectionRejected(Result<Job> result,
            AtomicBoolean databaseCalled) {
        Exception exception = result.fold(
                _ -> null,
                failure -> failure);

        assertInstanceOf(InvalidJobException.class, exception);
        assertTrue(exception.getMessage().contains(
                "cannot include parts allocated from call off stock"));
        assertFalse(databaseCalled.get());
    }

    private static CreateJobPart jobPartAllocatedFromCallOffStock() {
        return new CreateJobPart(
                1,
                1,
                true,
                true,
                List.of(),
                List.of());
    }

    private static DatabaseService databaseService(AtomicBoolean databaseCalled) {
        return (DatabaseService) Proxy.newProxyInstance(
                DatabaseService.class.getClassLoader(),
                new Class<?>[]{DatabaseService.class},
                (_, method, _) -> {
                    databaseCalled.set(true);
                    throw new AssertionError("Database should not be called: " + method.getName());
                });
    }
}
