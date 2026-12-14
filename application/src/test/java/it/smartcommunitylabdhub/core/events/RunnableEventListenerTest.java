/*
 * SPDX-FileCopyrightText: © 2025 DSLab - Fondazione Bruno Kessler
 *
 * SPDX-License-Identifier: Apache-2.0
 */

package it.smartcommunitylabdhub.core.events;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import it.smartcommunitylabdhub.authorization.UserAuthenticationManager;
import it.smartcommunitylabdhub.authorization.UserAuthenticationManagerBuilder;
import it.smartcommunitylabdhub.authorization.model.UserAuthentication;
import it.smartcommunitylabdhub.commons.exceptions.StoreException;
import it.smartcommunitylabdhub.commons.infrastructure.RunRunnable;
import it.smartcommunitylabdhub.core.runs.lifecycle.KindAwareRunLifecycleManager;
import it.smartcommunitylabdhub.runs.Run;
import it.smartcommunitylabdhub.runs.RunManager;
import it.smartcommunitylabdhub.runtimes.events.RunnableChangedEvent;
import java.io.Serializable;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;
import org.springframework.security.authentication.AuthenticationProvider;
import org.springframework.security.core.authority.SimpleGrantedAuthority;

/**
 * Runnable events never complete a run delete: a DELETED runnable (ex. cleanup of a completed run)
 * must never remove the run
 */
class RunnableEventListenerTest {

    private RunManager runService;
    private KindAwareRunLifecycleManager runManager;
    private ThreadPoolTaskScheduler scheduler;
    private RunnableEventListener listener;

    @BeforeEach
    void setUp() {
        runService = mock(RunManager.class);
        runManager = mock(KindAwareRunLifecycleManager.class);

        scheduler = new ThreadPoolTaskScheduler();
        scheduler.initialize();

        //the identity of the run owner, from the identity builder
        UserAuthenticationManager authenticationManager = mock(UserAuthenticationManager.class);
        when(authenticationManager.build("alice")).thenReturn(
            new UserAuthentication("alice", List.of(new SimpleGrantedAuthority("ROLE_USER")))
        );
        UserAuthenticationManagerBuilder authenticationManagerBuilder = mock(UserAuthenticationManagerBuilder.class);
        when(authenticationManagerBuilder.build(any(AuthenticationProvider.class))).thenReturn(authenticationManager);

        listener = new RunnableEventListener(runService, runManager);
        listener.setTaskScheduler(scheduler);
        listener.setAuthenticationManagerBuilder(authenticationManagerBuilder);
    }

    @AfterEach
    void tearDown() {
        scheduler.shutdown();
    }

    private Run run(String state) throws StoreException {
        Map<String, Serializable> status = new HashMap<>(Map.of("state", state));
        Run run = Run.builder().id("r1").kind("test+run").project("prj").user("alice").status(status).build();
        when(runService.find("r1")).thenReturn(run);
        return run;
    }

    private RunnableChangedEvent<RunRunnable> event(String state) {
        RunRunnable runnable = mock(RunRunnable.class);
        when(runnable.getId()).thenReturn("r1");
        when(runnable.getState()).thenReturn(state);
        when(runnable.getUser()).thenReturn("alice");
        return RunnableChangedEvent.build(runnable, null);
    }

    @ParameterizedTest
    @CsvSource(
        {
            "COMPLETED,DELETED",
            "ERROR,DELETED",
            "STOPPED,DELETED",
            "RUNNING,DELETED",
            "DELETING,DELETED",
            "COMPLETED,DELETING",
            "ERROR,DELETING",
            "STOPPED,DELETING",
            "RUNNING,DELETING",
            "DELETING,DELETING",
        }
    )
    void deletedRunnableNeverHandlesTheRun(String runState, String runnableState) throws Exception {
        run(runState);

        listener.receive(event(runnableState));

        verify(runManager, never()).handle(any(), anyString());
        verify(runManager, never()).handle(any(), anyString(), any());
        verify(runManager, never()).handle(any(), anyString(), any(), anyBoolean());
    }

    @Test
    void deletingRunMovesToErrorOnFailedDelete() throws Exception {
        Run run = run("DELETING");
        RunnableChangedEvent<RunRunnable> event = event("ERROR");

        listener.receive(event);

        verify(runManager).handle(eq(run), eq("ERROR"), eq(event.getRunnable()), eq(false));
    }

    @Test
    void deletingRunIgnoresOtherRunnableStates() throws Exception {
        run("DELETING");

        listener.receive(event("RUNNING"));

        verify(runManager, never()).handle(any(), anyString());
        verify(runManager, never()).handle(any(), anyString(), any());
        verify(runManager, never()).handle(any(), anyString(), any(), anyBoolean());
    }

    @Test
    void otherStatesAreStillHandled() throws Exception {
        Run run = run("RUNNING");
        RunnableChangedEvent<RunRunnable> event = event("COMPLETED");

        listener.receive(event);

        verify(runManager).handle(eq(run), eq("COMPLETED"), eq(event.getRunnable()), eq(false));
    }
}
