package campus.reservation.service;

import campus.reservation.common.result.PageResult;
import campus.reservation.dto.AdminReservationQueryDTO;
import campus.reservation.dto.ReservationCreateDTO;
import campus.reservation.dto.ReservationQueryDto;
import campus.reservation.vo.ReservationVO;

public interface ReservationService {

    /**
     * 用户预约（异步）
     * 返回 status = 0(INIT) 的订单，前端用 orderNo 轮询结果。
     */
    ReservationVO makeReservation(ReservationCreateDTO reservationCreateDTO);

    void cancelReservation(Long reservationId);

    PageResult getMyReservations(ReservationQueryDto reservationQueryDto);

    ReservationVO reservationVOResult(Long id);

    /** 按订单号查询（给前端轮询下单结果用） */
    ReservationVO getByOrderNo(String orderNo);

    PageResult page(AdminReservationQueryDTO queryDTO);
}
