package campus.reservation.service.impl;

import campus.reservation.common.exception.BusinessException;
import campus.reservation.common.utils.JwtUtil;
import campus.reservation.common.utils.PasswordUtil;
import campus.reservation.common.utils.UserContext;
import campus.reservation.dto.LoginDTO;
import campus.reservation.dto.PasswordUpdateDTO;
import campus.reservation.dto.RegisterDTO;
import campus.reservation.dto.UserUpdateDTO;
import campus.reservation.entity.User;
import campus.reservation.mapper.UserMapper;
import campus.reservation.service.TokenVersionService;
import campus.reservation.service.UserService;
import campus.reservation.vo.LoginVO;
import campus.reservation.vo.UserInfoVO;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.BeanUtils;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;

@Service
@RequiredArgsConstructor
public class UserServiceImpl implements UserService {

    private final UserMapper userMapper;
    private final JwtUtil jwtUtil;
    private final TokenVersionService tokenVersionService;

    @Override
    public void register(RegisterDTO dto) {
        String strengthMsg = PasswordUtil.checkStrength(dto.getPassword(), dto.getUsername());
        if (strengthMsg != null) {
            throw new BusinessException(strengthMsg);
        }
        if (userMapper.selectByUsername(dto.getUsername()) != null) {
            throw new BusinessException("用户名已存在");
        }

        User user = new User();
        BeanUtils.copyProperties(dto, user);
        user.setPassword(PasswordUtil.encode(dto.getPassword()));
        user.setRole(0);
        user.setStatus(1);
        user.setCreateTime(LocalDateTime.now());
        user.setUpdateTime(LocalDateTime.now());
        userMapper.insert(user);
    }

    @Override
    public LoginVO login(LoginDTO dto) {
        User userDB = userMapper.selectOne(new LambdaQueryWrapper<User>()
                .eq(User::getUsername, dto.getUsername()));

        // 注意：用户不存在和密码错误返回同一句话，避免账号枚举
        if (userDB == null || !PasswordUtil.matches(dto.getPassword(), userDB.getPassword())) {
            throw new BusinessException("账号或密码错误");
        }
        if (userDB.getStatus() == null || userDB.getStatus() != 1) {
            throw new BusinessException("账号已被禁用，请联系管理员");
        }

        // 老 MD5 数据：登录成功后立刻升级为 BCrypt，用户无感知
        if (!PasswordUtil.isBcrypt(userDB.getPassword())) {
            userMapper.update(null, new LambdaUpdateWrapper<User>()
                    .set(User::getPassword, PasswordUtil.encode(dto.getPassword()))
                    .set(User::getUpdateTime, LocalDateTime.now())
                    .eq(User::getId, userDB.getId()));
        }

        String token = jwtUtil.generateToken(userDB.getId(), tokenVersionService.getVersion(userDB.getId()));

        return LoginVO.builder()
                .token(token)
                .userId(userDB.getId())
                .nickname(userDB.getNickname())
                .role(userDB.getRole())
                .build();
    }

    @Override
    public UserInfoVO getUserInfo() {
        Long userId = UserContext.getUserId();
        User user = userMapper.selectById(userId);
        if (user == null) {
            throw new BusinessException("用户不存在");
        }
        UserInfoVO vo = new UserInfoVO();
        BeanUtils.copyProperties(user, vo);
        return vo;
    }

    @Override
    public void updateUserInfo(UserUpdateDTO dto) {
        Long userId = UserContext.getUserId();
        User user = new User();
        BeanUtils.copyProperties(dto, user);
        user.setId(userId);
        user.setUpdateTime(LocalDateTime.now());
        userMapper.updateById(user);
    }

    @Override
    public void updatePassword(PasswordUpdateDTO dto) {
        Long userId = UserContext.getUserId();
        User userDB = userMapper.selectById(userId);
        if (userDB == null) {
            throw new BusinessException("用户不存在");
        }
        // 1. 校验旧密码（原实现完全没校验，任何人拿到 Token 就能改密码）
        if (!PasswordUtil.matches(dto.getOldPassword(), userDB.getPassword())) {
            throw new BusinessException("旧密码不正确");
        }
        // 2. 新密码不能与旧密码相同
        if (dto.getOldPassword().equals(dto.getNewPassword())) {
            throw new BusinessException("新密码不能与旧密码相同");
        }
        // 3. 强度校验
        String strengthMsg = PasswordUtil.checkStrength(dto.getNewPassword(), userDB.getUsername());
        if (strengthMsg != null) {
            throw new BusinessException(strengthMsg);
        }

        // 4. 更新密码
        userMapper.update(null, new LambdaUpdateWrapper<User>()
                .set(User::getPassword, PasswordUtil.encode(dto.getNewPassword()))
                .set(User::getUpdateTime, LocalDateTime.now())
                .eq(User::getId, userId));

        // 5. 令牌版本 +1：当前设备和其他设备上的旧 Token 全部失效，必须重新登录
        tokenVersionService.increment(userId);
    }

    @Override
    public void logout() {
        Long userId = UserContext.getUserId();
        // 只递增版本号，不修改用户表：数据库没有 token_version 列也能正常工作
        tokenVersionService.increment(userId);
    }
}

