/*
 * SPDX-FileCopyrightText: Copyright (c) 2012-2025 Yegor Bugayenko
 * SPDX-License-Identifier: MIT
 */
package com.jcabi.beanstalk.maven.plugin;

import com.amazonaws.services.elasticbeanstalk.AbstractAWSElasticBeanstalk;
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
 *
 * @since 1.0
 */
final class EnvironmentTailTest {

    @Test
    void includesEveryInstanceLog(@TempDir final Path dir) throws IOException {
        MatcherAssert.assertThat(
            "each log is attributed to its originating EC2 instance in order",
            new Environment(
                new EnvironmentTailTest.Fixture(
                    List.of(
                        EnvironmentTailTest.info(
                            "i-first", Files.writeString(
                                dir.resolve("first.log"), String.format("startup OK%n")
                            )
                        ),
                        EnvironmentTailTest.info(
                            "i-second", Files.writeString(
                                dir.resolve("second.log"),
                                "deployment failed: missing configuration"
                            )
                        )
                    )
                ),
                "env"
            ).tail(),
            Matchers.stringContainsInOrder(
                "i-first", "startup OK", "i-second", "deployment failed: missing configuration"
            )
        );
    }

    @Test
    void includesSingleInstanceLog(@TempDir final Path dir) throws IOException {
        MatcherAssert.assertThat(
            "the only returned log is still included",
            new Environment(
                new EnvironmentTailTest.Fixture(
                    List.of(
                        EnvironmentTailTest.info(
                            "i-only", Files.writeString(dir.resolve("only.log"), "ready")
                        )
                    )
                ),
                "env"
            ).tail(),
            Matchers.containsString("ready")
        );
    }

    @Test
    void reportsUnreadableLog(@TempDir final Path dir) {
        Assertions.assertThrows(
            IllegalStateException.class,
            () -> new Environment(
                new EnvironmentTailTest.Fixture(
                    List.of(EnvironmentTailTest.info("i-missing", dir.resolve("missing")))
                ),
                "env"
            ).tail(),
            "an unreadable download must fail rather than silently return no logs"
        );
    }

    private static EnvironmentInfoDescription info(final String id, final Path log) {
        return new EnvironmentInfoDescription().withEc2InstanceId(id)
            .withMessage(log.toUri().toString());
    }

    /**
     * Fixture returning genuine SDK objects without contacting AWS.
     *
     * @since 1.0
     */
    private static final class Fixture extends AbstractAWSElasticBeanstalk {

        /**
         * Instance log descriptions.
         */
        private final List<EnvironmentInfoDescription> infos;

        private Fixture(final List<EnvironmentInfoDescription> descriptions) {
            super();
            this.infos = descriptions;
        }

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
            return new RetrieveEnvironmentInfoResult().withEnvironmentInfo(this.infos);
        }
    }
}
