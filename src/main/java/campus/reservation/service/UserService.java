package campus.reservation.service;

import campus.reservation.dto.LoginDTO;
import campus.reservation.dto.PasswordUpdateDTO;
import campus.reservation.dto.RegisterDTO;
import campus.reservation.dto.UserUpdateDTO;
import campus.reservation.vo.LoginVO;
import campus.reservation.vo.UserInfoVO;

public interface UserService {

    void register(RegisterDTO dto);

    LoginVO login(LoginDTO dto);

    UserInfoVO getUserInfo();

    void updateUserInfo(UserUpdateDTO userUpdateDTO);

    void updatePassword(PasswordUpdateDTO passwordUpdateDTO);

    /** 退出登录：tokenVersion + 1，使当前用户所有未过期 Token 失效 */
    void logout();
}
