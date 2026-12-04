package io.github.httprunner;

import io.github.httprunner.TestCaseSummary;
import io.github.httprunner.Step;
import io.github.httprunner.TestCase;
import io.github.httprunner.TestCaseRunner;
import org.h2.jdbcx.JdbcDataSource;
import org.testng.annotations.DataProvider;
import org.testng.annotations.Test;

import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.UUID;

import static java.util.Collections.emptyMap;
import static java.util.Collections.singletonMap;
import static org.testng.Assert.assertEquals;
import static org.testng.Assert.assertTrue;
import static org.testng.Assert.expectThrows;

class SqlCaseTest {
    @Test
    void referenceStepUsesTheChildCaseDataSource() {
        JdbcDataSource database = new JdbcDataSource();
        database.setURL("jdbc:h2:mem:" + UUID.randomUUID());
        TestCase child = TestCase.of(Config.of("子用例").withDataSource(database),
                SqlStep.of("查询").query("SELECT 73 AS \"id\"")
                        .validate().assertEqual("rows[0].id", 73, "查询结果")
        );
        TestCase parent = TestCase.of(Config.of("父用例"), Step.of("调用子用例").callRefCase(child));

        new TestCaseRunner().run(parent);
    }

    @Test
    void reportsMissingCaseDataSource() {
        TestCase testCase = TestCase.of(Config.of("查询"), SqlStep.of("查询").query("SELECT 1"));

        IllegalStateException failure = expectThrows(IllegalStateException.class,
                () -> new TestCaseRunner().run(testCase));

        assertTrue(failure.getMessage().contains("Config.withDataSource"));
    }

    @DataProvider
    static Object[][] autoCommitModes() {
        return new Object[][] { { true }, { false } };
    }

    @Test(dataProvider = "autoCommitModes")
    void insertsUpdatesAndDeletesAnOrderAndAssertsAffectedRows(boolean autoCommit) throws SQLException {
        JdbcDataSource database = new JdbcDataSource();
        database.setURL("jdbc:h2:mem:" + UUID.randomUUID() + ";AUTOCOMMIT=" + autoCommit);
        try (Connection keepOpen = database.getConnection(); Statement setup = keepOpen.createStatement()) {
            assertEquals(keepOpen.getAutoCommit(), autoCommit);
            setup.execute("CREATE TABLE orders (id INT PRIMARY KEY, price DECIMAL(6,2), note VARCHAR(100))");
            TestCase order = TestCase.of(Config.of("读写订单").withDataSource(database),
                    SqlStep.of("写入订单").update("INSERT INTO orders VALUES (?, ?, ?)",
                                    73, new BigDecimal("19.75"), (Object) null)
                            .validate().assertEqual("affectedRows", 1, "新增一条"),
                    SqlStep.of("查询订单").query("SELECT price AS \"price\", note AS \"note\" FROM orders")
                            .validate().assertEqual("rows[0].price", new BigDecimal("19.75"), "精确价格")
                            .assertEqual("rows[0].note", null, "空备注"),
                    SqlStep.of("比较整行").query("SELECT price AS \"price\" FROM orders")
                            .validate().assertEqual("rows[0]", singletonMap("price", 19.75), "整行比较价格"),
                    SqlStep.of("修改备注").update("UPDATE orders SET note = ? WHERE id = ?", "已校验", 73)
                            .validate().assertEqual("affectedRows", 1, "更新一条"),
                    SqlStep.of("校验修改").query("SELECT note AS \"note\" FROM orders WHERE id = ?", 73)
                            .validate().assertEqual("rows[0].note", "已校验", "更新后的备注"),
                    SqlStep.of("删除订单").update("DELETE FROM orders WHERE id = ?", 73)
                            .validate().assertEqual("affectedRows", 1, "删除一条"),
                    SqlStep.of("校验已删除").query("SELECT id FROM orders WHERE id = ?", 73)
                            .validate().assertLengthEqual("rows", 0, "订单不存在"),
                    SqlStep.of("无匹配的更新").update("UPDATE orders SET note = ? WHERE id = ?", "已校验", 73)
                            .validate().assertEqual("affectedRows", 0, "没有受影响的行")
            );

            new TestCaseRunner().run(order, "订单", emptyMap());
        }
    }

    @Test
    void queriesOrdersAndPassesAnExtractedValueToTheNextStep() throws SQLException {
        JdbcDataSource database = new JdbcDataSource();
        database.setURL("jdbc:h2:mem:" + UUID.randomUUID());
        try (Connection keepOpen = database.getConnection(); Statement setup = keepOpen.createStatement()) {
            setup.execute("CREATE TABLE orders (id INT PRIMARY KEY, note VARCHAR(100))");
            setup.execute("INSERT INTO orders VALUES (73, 'buyer''s order')");
            TestCase order = TestCase.of(Config.of("核对订单").withDataSource(database).export("orderId"),
                    SqlStep.of("按备注找订单")
                            .withVariables(singletonMap("columnPath", "rows[0].id"))
                            .query("SELECT id AS \"id\" FROM orders WHERE note = ?", "$note")
                            .extract().withJmesPath("$columnPath", "orderId").validate()
                            .assertLengthEqual("rows", 1, "找到一条订单"),
                    SqlStep.of("按订单号查备注")
                            .query("SELECT note AS \"note\" FROM orders WHERE id = ?", "$orderId")
                            .validate().assertEqual("rows[0].note", "$note", "订单备注")
            );

            TestCaseSummary result = new TestCaseRunner().execute(order, "订单", singletonMap("note", "buyer's order"));

            result.throwIfFailed();
            assertEquals(result.getExportedVariables().get("orderId").intValue(), 73);
        }
    }

    @Test
    void rejectsFractionalPriceWhenAnIntegerPriceWasExpected() {
        JdbcDataSource database = new JdbcDataSource();
        database.setURL("jdbc:h2:mem:" + UUID.randomUUID());
        TestCase order = TestCase.of(Config.of("核对价格").withDataSource(database),
                SqlStep.of("核对价格").query("SELECT 19.75 AS \"price\"")
                        .validate().assertEqual("rows[0].price", 19, "价格必须一致")
        );

        AssertionError failure = expectThrows(AssertionError.class,
                () -> new TestCaseRunner().run(order, "价格", emptyMap()));

        assertTrue(failure.getMessage().contains("expected 19, actual 19.75"));
    }

    @Test
    void reportsJdbcFailureWithTheOriginalCause() throws SQLException {
        JdbcDataSource database = new JdbcDataSource();
        database.setURL("jdbc:h2:mem:" + UUID.randomUUID());
        try (Connection keepOpen = database.getConnection(); Statement setup = keepOpen.createStatement()) {
            setup.execute("CREATE TABLE orders (id INT PRIMARY KEY, note VARCHAR(100))");
            setup.execute("INSERT INTO orders VALUES (73, 'initial')");
            String note = "fixture-secret-value";
            TestCase order = TestCase.of(Config.of("重复订单").withDataSource(database),
                    SqlStep.of("写入重复订单")
                            .update("INSERT INTO orders VALUES (?, ?)", 73, note)
            );

            IllegalStateException failure = expectThrows(IllegalStateException.class,
                    () -> new TestCaseRunner().run(order, "订单", emptyMap()));

            assertTrue(failure.getMessage().contains("SQLState 23505"));
            assertTrue(failure.getCause() instanceof SQLException);
            assertTrue(failure.getCause().getMessage().contains("INSERT INTO orders"));
        }
    }
}
