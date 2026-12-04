package example.httprunner;

import io.github.httprunner.Api;
import io.github.httprunner.IAPI;
import io.github.httprunner.Step;

final class OrderApis {
    static final IAPI CREATE_ORDER = new Api(
            Step.of("下单接口").post("/orders/$sku")
                    .withHeader("Authorization", "Bearer $token")
                    .extract().withJmesPath("body.id", "orderId")
                    .validate().assertEqual("status_code", 201, "订单已创建")
    );

    static final IAPI GET_ORDER = new Api(
            Step.of("查询订单接口").get("/orders/$orderId")
                    .withHeader("Authorization", "Bearer $token")
                    .validate().assertEqual("status_code", 200, "订单查询成功")
    );

    static final IAPI CANCEL_ORDER = new Api(
            Step.of("取消订单接口").delete("/orders/$orderId")
                    .withHeader("Authorization", "Bearer $token")
    );

    private OrderApis() {
    }
}
