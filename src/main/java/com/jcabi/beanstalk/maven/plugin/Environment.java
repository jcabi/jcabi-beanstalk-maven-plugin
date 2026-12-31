/*
 * SPDX-FileCopyrightText: Copyright (c) 2012-2025 Yegor Bugayenko
 * SPDX-License-Identifier: MIT
 */
package com.jcabi.beanstalk.maven.plugin;

import com.amazonaws.services.elasticbeanstalk.AWSElasticBeanstalk;
import com.amazonaws.services.elasticbeanstalk.model.DescribeEnvironmentsRequest;
import com.amazonaws.services.elasticbeanstalk.model.DescribeEnvironmentsResult;
import com.amazonaws.services.elasticbeanstalk.model.DescribeEventsRequest;
import com.amazonaws.services.elasticbeanstalk.model.DescribeEventsResult;
import com.amazonaws.services.elasticbeanstalk.model.EnvironmentDescription;
import com.amazonaws.services.elasticbeanstalk.model.EnvironmentInfoDescription;
import com.amazonaws.services.elasticbeanstalk.model.EnvironmentInfoType;
import com.amazonaws.services.elasticbeanstalk.model.EventDescription;
import com.amazonaws.services.elasticbeanstalk.model.RequestEnvironmentInfoRequest;
import com.amazonaws.services.elasticbeanstalk.model.RetrieveEnvironmentInfoRequest;
import com.amazonaws.services.elasticbeanstalk.model.TerminateEnvironmentRequest;
import com.amazonaws.services.elasticbeanstalk.model.TerminateEnvironmentResult;
import com.amazonaws.services.elasticbeanstalk.model.UpdateEnvironmentRequest;
import com.amazonaws.services.elasticbeanstalk.model.UpdateEnvironmentResult;
import com.jcabi.aspects.Loggable;
import com.jcabi.log.Logger;
import jakarta.validation.constraints.NotNull;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.concurrent.TimeUnit;
import lombok.EqualsAndHashCode;
import org.apache.commons.io.IOUtils;

/**
 * EBT environment.
 *
 * @since 0.3
 */
@EqualsAndHashCode(of = { "client", "eid" })
@Loggable(Loggable.DEBUG)
final class Environment {

    /**
     * For how long we can wait until env reaches certain status.
     */
    private static final long DELAY_MS = TimeUnit.MINUTES.toMillis(30L);

    /**
     * AWS beanstalk client.
     */
    private final transient AWSElasticBeanstalk client;

    /**
     * Environment ID.
     */
    private final transient String eid;

    /**
     * Public ctor.
     *
     * @param clnt The client
     * @param idnt Environment ID
     */
    Environment(@NotNull final AWSElasticBeanstalk clnt,
        @NotNull final String idnt) {
        this.client = clnt;
        this.eid = idnt;
    }

    @Override
    public String toString() {
        final EnvironmentDescription desc = this.description();
        return String.format(
            "%s/%s/%s",
            desc.getEnvironmentName(), desc.getEnvironmentId(), desc.getCNAME()
        );
    }

    /**
     * Is it primary environment in the application?
     *
     * @return TRUE if this environment is attached to the main CNAME
     */
    boolean primary() {
        final EnvironmentDescription desc = this.description();
        final String prefix = String.format("%s.", desc.getApplicationName());
        final String cname = desc.getCNAME();
        final boolean primary = this.stable()
            && cname != null && cname.startsWith(prefix);
        if (primary) {
            Logger.info(
                this,
                "Environment '%s' considered primary", this
            );
        } else {
            Logger.info(
                this,
                "Environment '%s' considered secondary since its CNAME doesn't start with '%s'",
                this, prefix
            );
        }
        return primary;
    }

    /**
     * Get environment name.
     *
     * @return Name of it
     */
    String name() {
        return this.description().getEnvironmentName();
    }

    /**
     * Environment is in Green health?
     *
     * @return TRUE if environment is in Green health
     */
    boolean green() {
        return this.stable() && "Green".equals(this.description().getHealth());
    }

    /**
     * Wait for stable state, and return TRUE if achieved or FALSE if not.
     *
     * @return TRUE if environment is stable
     */
    boolean stable() {
        return this.until(
            new Environment.Barrier() {
                @Override
                public String message() {
                    return "stable state";
                }

                @Override
                public boolean allow(final EnvironmentDescription desc) {
                    return !desc.getStatus().matches(".*ing$");
                }
            }
        );
    }

    /**
     * Is it terminated?
     *
     * @return Yes or no
     */
    boolean terminated() {
        return this.stable()
            && "Terminated".equals(this.description().getStatus());
    }

    /**
     * Terminate environment.
     */
    void terminate() {
        if (!this.stable()) {
            throw new DeploymentException(
                String.format(
                    "env '%s' is not stable, can't terminate",
                    this.eid
                )
            );
        }
        if (!this.terminated()) {
            final TerminateEnvironmentResult res =
                this.client.terminateEnvironment(
                    new TerminateEnvironmentRequest()
                        .withEnvironmentId(this.eid)
                        .withTerminateResources(true)
                );
            Logger.info(
                this,
                "Environment '%s/%s/%s' is terminated (label:'%s', status:%s)",
                res.getApplicationName(), res.getEnvironmentName(),
                res.getEnvironmentId(),
                res.getVersionLabel(), res.getStatus()
            );
        }
    }

    /**
     * Get latest events.
     *
     * @return Collection of events
     */
    String[] events() {
        if (!this.stable()) {
            throw new DeploymentException(
                String.format(
                    "env '%s' is not stable, can't get list of events",
                    this.eid
                )
            );
        }
        final DescribeEventsResult res = this.client.describeEvents(
            new DescribeEventsRequest().withEnvironmentId(this.eid)
        );
        final Collection<String> events = new ArrayList<>(0);
        for (final EventDescription desc : res.getEvents()) {
            events.add(
                String.format("[%s]: %s", desc.getSeverity(), desc.getMessage())
            );
        }
        return events.toArray(new String[0]);
    }

    /**
     * Tail log.
     *
     * @return Full text of tail log from the environment
     */
    String tail() {
        if (!this.stable()) {
            throw new DeploymentException(
                String.format(
                    "env '%s' is not stable, can't get TAIL report",
                    this.eid
                )
            );
        }
        if (this.terminated()) {
            throw new DeploymentException(
                String.format(
                    "env '%s' is terminated, can't get TAIL report",
                    this.eid
                )
            );
        }
        this.client.requestEnvironmentInfo(
            new RequestEnvironmentInfoRequest()
                .withEnvironmentId(this.eid)
                .withInfoType(EnvironmentInfoType.Tail)
        );
        List<EnvironmentInfoDescription> infos;
        final long start = System.currentTimeMillis();
        do {
            if (System.currentTimeMillis() - start > Environment.DELAY_MS) {
                throw new DeploymentException(
                    String.format(
                        "env '%s' doesn't report its TAIL, time out",
                        this.eid
                    )
                );
            }
            Logger.info(
                this,
                "Waiting for TAIL report of %s",
                this.eid
            );
            infos = this.infos();
        } while (infos.isEmpty());
        final StringBuilder report = new StringBuilder();
        for (final EnvironmentInfoDescription info : infos) {
            report.append("Instance ").append(info.getEc2InstanceId()).append('\n');
            try (InputStream stream = URI.create(info.getMessage()).toURL().openStream()) {
                report.append(IOUtils.toString(stream, StandardCharsets.UTF_8)).append('\n');
            } catch (final IOException ex) {
                throw new IllegalStateException(ex);
            }
        }
        return report.toString();
    }

    /**
     * Update this environment with a new version.
     *
     * @param version The version to update to
     */
    void update(final Version version) {
        final UpdateEnvironmentResult res = this.client.updateEnvironment(
            new UpdateEnvironmentRequest()
                .withEnvironmentId(this.eid)
                .withVersionLabel(version.label())
        );
        Logger.info(
            this,
            "Environment '%s' updated to '%s'",
            res.getEnvironmentId(), res.getVersionLabel()
        );
    }

    private List<EnvironmentInfoDescription> infos() {
        return this.client.retrieveEnvironmentInfo(
            new RetrieveEnvironmentInfoRequest()
                .withEnvironmentId(this.eid)
                .withInfoType(EnvironmentInfoType.Tail)
        ).getEnvironmentInfo();
    }

    private EnvironmentDescription description() {
        final DescribeEnvironmentsResult res = this.client.describeEnvironments(
            new DescribeEnvironmentsRequest()
                .withEnvironmentIds(this.eid)
        );
        if (res.getEnvironments().isEmpty()) {
            throw new DeploymentException(
                String.format("environment '%s' not found", this.eid)
            );
        }
        final EnvironmentDescription desc = res.getEnvironments().get(0);
        Logger.debug(
            this,
            "ID=%s, env=%s, app=%s, CNAME=%s, label=%s, template=%s, status=%s, health=%s",
            desc.getEnvironmentId(), desc.getEnvironmentName(),
            desc.getApplicationName(), desc.getCNAME(),
            desc.getVersionLabel(), desc.getTemplateName(), desc.getStatus(),
            desc.getHealth()
        );
        return desc;
    }

    private boolean until(final Environment.Barrier barrier) {
        boolean passed = false;
        final long start = System.currentTimeMillis();
        while (true) {
            final EnvironmentDescription desc = this.description();
            if (barrier.allow(desc)) {
                passed = true;
                Logger.info(
                    this,
                    "Environment '%s/%s/%s': health=%s, status=%s",
                    desc.getApplicationName(), desc.getEnvironmentName(),
                    desc.getEnvironmentId(), desc.getHealth(),
                    desc.getStatus()
                );
                break;
            }
            Logger.info(
                this,
                "Environment '%s/%s/%s': health=%s, status=%s (waiting for %s, %[ms]s)",
                desc.getApplicationName(), desc.getEnvironmentName(),
                desc.getEnvironmentId(), desc.getHealth(),
                desc.getStatus(), barrier.message(),
                System.currentTimeMillis() - start
            );
            if (System.currentTimeMillis() - start > Environment.DELAY_MS) {
                Logger.warn(
                    this,
                    "Environment failed to reach '%s' after %[ms]s",
                    barrier.message(), System.currentTimeMillis() - start
                );
                break;
            }
            try {
                TimeUnit.MINUTES.sleep(1);
            } catch (final InterruptedException ex) {
                Thread.currentThread().interrupt();
                throw new DeploymentException(ex);
            }
        }
        return passed;
    }

    /**
     * Barrier before the next operation.
     *
     * @since 0.3
     */
    private interface Barrier {

        /**
         * Can we continue?
         *
         * @param desc Description of environment
         * @return TRUE if we can continue, FALSE if extra cycle of waiting
         *  is required
         */
        boolean allow(EnvironmentDescription desc);

        /**
         * What are we waiting for?
         *
         * @return Message to show in log
         */
        String message();
    }
}
