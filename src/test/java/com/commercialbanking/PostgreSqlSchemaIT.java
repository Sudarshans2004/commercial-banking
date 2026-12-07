package com.commercialbanking;

import org.junit.jupiter.api.Test;
import org.springframework.boot.SpringApplication;
import org.springframework.context.ConfigurableApplicationContext;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.Statement;

import static org.junit.jupiter.api.Assertions.*;

class PostgreSqlSchemaIT {

    @Test
    void startsApplicationWithPostgreSqlAndFlyway()
            throws Exception {

        try (ConfigurableApplicationContext context =
                     SpringApplication.run(
                             CommercialBankingApplication.class,
                             "--server.port=0",
                             "--spring.profiles.active=integration"
                     )) {

            assertTrue(context.isActive());

            DataSource dataSource =
                    context.getBean(DataSource.class);

            try (Connection connection =
                         dataSource.getConnection();

                 Statement statement =
                         connection.createStatement();

                 ResultSet resultSet =
                         statement.executeQuery(
                                 """
                                 SELECT current_database(),
                                        current_user
                                 """
                         )) {

                assertEquals(
                        "PostgreSQL",
                        connection.getMetaData()
                                .getDatabaseProductName()
                );

                assertTrue(resultSet.next());

                assertEquals(
                        "banking_test",
                        resultSet.getString(1)
                );

                assertEquals(
                        "banking_app",
                        resultSet.getString(2)
                );

                System.out.println(
                        "PostgreSQL schema validation successful"
                );

                System.out.println(
                        "Database: " + resultSet.getString(1)
                );

                System.out.println(
                        "Runtime user: " + resultSet.getString(2)
                );
            }
        }
    }
}