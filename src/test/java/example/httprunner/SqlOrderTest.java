package example.httprunner;

import io.github.httprunner.Config;
import io.github.httprunner.SqlStep;
import io.github.httprunner.TestCase;
import io.github.httprunner.TestCaseRunner;
import io.github.httprunner.TestCaseYaml;
import org.h2.jdbcx.JdbcDataSource;
import org.testng.annotations.Test;

import java.net.URISyntaxException;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.UUID;
import java.util.function.Function;

import static java.util.Collections.singletonMap;

public class SqlOrderTest {
    @Test
    public void createsAndConfirmsAnOrderUsingSql() throws SQLException {
        runWithDatabase(SqlOrderTest::javaCase);
    }

    @Test
    public void createsAndConfirmsAnOrderFromYaml() throws SQLException, URISyntaxException {
        Path yaml = Paths.get(SqlOrderTest.class.getResource("/examples/sql-order.yaml").toURI());
        runWithDatabase(database -> TestCaseYaml.fromYaml(yaml, database));
    }

    private void runWithDatabase(Function<JdbcDataSource, TestCase> definition) throws SQLException {
        JdbcDataSource database = new JdbcDataSource();
        database.setURL("jdbc:h2:mem:" + UUID.randomUUID());

        // Keep this connection open so all steps can access the same in-memory database.
        try (Connection connection = database.getConnection(); Statement schema = connection.createStatement()) {
            schema.execute("CREATE TABLE orders (id INT PRIMARY KEY, sku VARCHAR(32), state VARCHAR(16))");
            new TestCaseRunner().run(definition.apply(database));
        }
    }

    private static TestCase javaCase(JdbcDataSource database) {
        return TestCase.of(
                Config.of("SQL 演示：创建并确认订单").withDataSource(database)
                        .withVariables(singletonMap("sku", "SKU-STOCK")),

                SqlStep.of("创建订单")
                        .update("INSERT INTO orders (id, sku, state) VALUES (?, ?, ?)", 1, "$sku", "CREATED")
                        .validate().assertEqual("affectedRows", 1, "新增一条订单"),

                SqlStep.of("按商品查询订单号")
                        .query("SELECT id AS \"id\" FROM orders WHERE sku = ?", "$sku")
                        .extract().withJmesPath("rows[0].id", "orderId")
                        .validate().assertLengthEqual("rows", 1, "找到一条订单"),

                SqlStep.of("确认订单")
                        .update("UPDATE orders SET state = ? WHERE id = ?", "CONFIRMED", "$orderId")
                        .validate().assertEqual("affectedRows", 1, "更新一条订单"),

                SqlStep.of("核对数据库中的订单状态")
                        .query("SELECT state AS \"state\" FROM orders WHERE id = ?", "$orderId")
                        .validate().assertEqual("rows[0].state", "CONFIRMED", "订单已确认"),

                SqlStep.of("删除订单")
                        .update("DELETE FROM orders WHERE id = ?", "$orderId")
                        .validate().assertEqual("affectedRows", 1, "删除一条订单"),

                SqlStep.of("核对订单已删除")
                        .query("SELECT id AS \"id\" FROM orders WHERE id = ?", "$orderId")
                        .validate().assertLengthEqual("rows", 0, "订单已删除")
        );
    }
}
