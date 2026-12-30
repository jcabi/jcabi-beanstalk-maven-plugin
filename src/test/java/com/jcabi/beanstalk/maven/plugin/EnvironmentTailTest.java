/*
 * SPDX-FileCopyrightText: Copyright (c) 2012-2026 Yegor Bugayenko
 * SPDX-License-Identifier: MIT
 */
package com.jcabi.beanstalk.maven.plugin;

import com.amazonaws.services.elasticbeanstalk.AbstractAWSElasticBeanstalk;
import com.amazonaws.services.elasticbeanstalk.AWSElasticBeanstalk;
import com.amazonaws.services.elasticbeanstalk.model.DescribeEnvironmentsRequest;
import com.amazonaws.services.elasticbeanstalk.model.DescribeEnvironmentsResult;
import com.amazonaws.services.elasticbeanstalk.model.EnvironmentDescription;
import com.amazonaws.services.elasticbeanstalk.model.EnvironmentInfoDescription;
import com.amazonaws.services.elasticbeanstalk.model.EnvironmentInfoType;
import com.amazonaws.services.elasticbeanstalk.model.RequestEnvironmentInfoRequest;
import com.amazonaws.services.elasticbeanstalk.model.RequestEnvironmentInfoResult;
import com.amazonaws.services.elasticbeanstalk.model.RetrieveEnvironmentInfoRequest;
import com.amazonaws.services.elasticbeanstalk.model.RetrieveEnvironmentInfoResult;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.hamcrest.MatcherAssert;
import org.hamcrest.Matchers;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Tests of the tail report with locally available log files.
 * @since 1.0
 */
final class EnvironmentTailTest {

    @Test
    void includesEveryInstanceLog(@TempDir final Path dir) throws IOException {
        final Path first = Files.writeString(dir.resolve("first.log"), "startup OK\n");
        final Path second = Files.writeString(
            dir.resolve("second.log"), "deployment failed: missing configuration"
        );
        final String report = new Environment(
            EnvironmentTailTest.client(List.of(
                EnvironmentTailTest.info("i-first", first),
                EnvironmentTailTest.info("i-second", second)
            )), "env"
        ).tail();
        MatcherAssert.assertThat(
            "both instance reports must be present in their original order",
            report,
            Matchers.containsString("startup OK")
        );
        MatcherAssert.assertThat(
            "a failure in a later instance must not be hidden",
            report, Matchers.containsString("deployment failed: missing configuration")
        );
        MatcherAssert.assertThat(
            "each log is attributed to its originating EC2 instance",
            report, Matchers.stringContainsInOrder(
                "i-first", "startup OK", "i-second", "deployment failed"
            )
        );
    }

    @Test
    void includesSingleInstanceLog(@TempDir final Path dir) throws IOException {
        final Path log = Files.writeString(dir.resolve("only.log"), "ready");
        MatcherAssert.assertThat(
            "the only returned log is still included",
            new Environment(EnvironmentTailTest.client(List.of(
                EnvironmentTailTest.info("i-only", log)
            )), "env").tail(),
            Matchers.containsString("ready")
        );
    }

    @Test
    void reportsUnreadableLog(@TempDir final Path dir) {
        Assertions.assertThrows(
            IllegalStateException.class,
            () -> new Environment(EnvironmentTailTest.client(List.of(
                EnvironmentTailTest.info("i-missing", dir.resolve("missing"))
            )), "env").tail(),
            "an unreadable download must fail rather than silently return no logs"
        );
    }

    /**
     * Local fixture that returns genuine SDK model results, without contacting AWS.
     * @param infos Instance log descriptions
     * @return Fixture client
     */
    private static AWSElasticBeanstalk client(final List<EnvironmentInfoDescription> infos) {
        return new AbstractAWSElasticBeanstalk() {
            @Override
            public DescribeEnvironmentsResult describeEnvironments(
                final DescribeEnvironmentsRequest request
            ) {
                return new DescribeEnvironmentsResult().withEnvironments(
                    new EnvironmentDescription().withStatus("Ready").withHealth("Red")
                );
            }

            @Override
            public RequestEnvironmentInfoResult requestEnvironmentInfo(
                final RequestEnvironmentInfoRequest request
            ) {
                MatcherAssert.assertThat(
                    "tail logs must be requested",
                    request.getInfoType(), Matchers.equalTo(EnvironmentInfoType.Tail.toString())
                );
                return new RequestEnvironmentInfoResult();
            }

            @Override
            public RetrieveEnvironmentInfoResult retrieveEnvironmentInfo(
                final RetrieveEnvironmentInfoRequest request
            ) {
                MatcherAssert.assertThat(
                    "tail logs must be retrieved",
                    request.getInfoType(), Matchers.equalTo(EnvironmentInfoType.Tail.toString())
                );
                return new RetrieveEnvironmentInfoResult().withEnvironmentInfo(infos);
            }
        };
    }

    /**
     * A log description for a real local file URL.
     * @param id Instance ID
     * @param log Log file
     * @return Description
     */
    private static EnvironmentInfoDescription info(final String id, final Path log) {
        return new EnvironmentInfoDescription().withEc2InstanceId(id)
            .withMessage(log.toUri().toString());
    }
}
