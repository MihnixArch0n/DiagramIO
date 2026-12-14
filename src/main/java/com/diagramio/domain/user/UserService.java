package com.diagramio.domain.user;

import com.diagramio.domain.auth.AccessToken;
import com.diagramio.domain.auth.AccessTokenDenylist;
import com.diagramio.domain.auth.PasswordHasher;
import com.diagramio.domain.exception.InvalidInputException;
import com.diagramio.domain.exception.NotFoundException;
import java.util.UUID;

/** Nghiệp vụ tài khoản của người đang đăng nhập: xem thông tin, đổi mật khẩu. */
public class UserService {

    private final UserRepository userRepository;
    private final PasswordHasher passwordHasher;
    private final AccessTokenDenylist denylist;

    public UserService(UserRepository userRepository, PasswordHasher passwordHasher, AccessTokenDenylist denylist) {
        this.userRepository = userRepository;
        this.passwordHasher = passwordHasher;
        this.denylist = denylist;
    }

    public User getById(UUID userId) {
        return userRepository.findById(userId)
                .orElseThrow(() -> new NotFoundException("User not found"));
    }

    public void changePassword(AccessToken accessToken, String currentPassword, String newPassword) {
        User user = getById(accessToken.userId());
        if (!passwordHasher.matches(currentPassword, user.passwordHash())) {
            throw new InvalidInputException("Current password is incorrect");
        }
        User updated = user.withPasswordHash(passwordHasher.hash(newPassword));
        denylist.revoke(accessToken);
        userRepository.save(updated);
    }
}
