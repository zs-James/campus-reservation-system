package campus.reservation.controller.user;

import campus.reservation.common.result.PageResult;
import campus.reservation.common.result.Result;
import campus.reservation.dto.ReservationCreateDTO;
import campus.reservation.dto.ReservationQueryDto;
import campus.reservation.service.ReservationService;
import campus.reservation.vo.ReservationVO;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springdoc.core.annotations.ParameterObject;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/reservations")
@RequiredArgsConstructor
@Slf4j
@Tag(name = "用户预约相关接口")
public class ReservationController {

    private final ReservationService reservationService;

    /**
     * 用户预约。
     * 注意：该接口现在返回 status=0(INIT) 的订单，真正的落库由 MQ 消费者异步完成，
     * 前端应该拿着 orderNo 去轮询 GET /api/reservations/{orderNo}/result。
     */
    @Operation(summary = "用户预约（异步，返回订单号）")
    @PostMapping
    public Result<ReservationVO> makeReservation(@Valid @RequestBody ReservationCreateDTO dto) {
        return Result.success(reservationService.makeReservation(dto));
    }

    @Operation(summary = "用户取消预约")
    @PostMapping("/{id}/cancel")
    public Result<Void> cancelReservation(@PathVariable("id") Long id) {
        reservationService.cancelReservation(id);
        return Result.success();
    }

    @Operation(summary = "我的预约")
    @GetMapping("/my")
    public Result<PageResult> getMyReservations(@Valid @ParameterObject ReservationQueryDto queryDto) {
        return Result.success(reservationService.getMyReservations(queryDto));
    }

    @Operation(summary = "预约详情")
    @GetMapping("/{id}")
    public Result<ReservationVO> reservationVOResult(@PathVariable("id") Long id) {
        return Result.success(reservationService.reservationVOResult(id));
    }

    /**
     * 下单结果轮询。前端 POST /api/reservations 拿到 orderNo 后，
     * 每 1~2 秒调一次本接口，直到 status 不再是 0(INIT)：
     *   1 已预约成功；2 已取消；3 已过期；4 预约失败。
     */
    @Operation(summary = "按下单号查询处理结果（前端轮询用）")
    @GetMapping("/{orderNo}/result")
    public Result<ReservationVO> result(@PathVariable("orderNo") String orderNo) {
        return Result.success(reservationService.getByOrderNo(orderNo));
    }
}
