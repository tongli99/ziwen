package com.tong.ziwen.auth.service;

import org.springframework.dao.DuplicateKeyException;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Service;

import com.tong.ziwen.auth.model.ParentAccount;
import com.tong.ziwen.auth.model.ParentAccountRepository;
import com.tong.ziwen.common.exception.BizException;
import lombok.RequiredArgsConstructor;

/**
 * 家长账号的业务层：注册与登录。与娃档案、聊天窗口（UserService）分开——
 * 账号是“谁在用”，娃是“给谁用”，两件事各自的表、各自的校验。
 * 表的读写走 {@link ParentAccountRepository}。
 */
@Service
@RequiredArgsConstructor
public class AccountService {

    /**
     * BCrypt 哈希器：无状态、线程安全，直接持有即可，没必要单独注册成 Bean。
     * 只引入 spring-security-crypto 这一个密码学模块，不引 Spring Security 全套。
     */
    private final BCryptPasswordEncoder passwordEncoder = new BCryptPasswordEncoder();

    private final ParentAccountRepository parentAccountRepository;

    /**
     * 家长注册：密码哈希落库，返回新账号。
     *
     * <p>重名不靠先查后插判断（两步之间有并发窗口），直接依赖 username 上的
     * UNIQUE 约束兜底。撞约束时 Spring 把 SQLException 翻译成
     * {@link DuplicateKeyException}——前提是错误码表里查得到 SQLite：
     * Spring 自带的表没收录它，靠 classpath 根的 sql-error-codes.xml 补了
     * “错误码 19 → 重复键”的映射；没有那份文件，异常会掉进
     * UncategorizedSQLException（“未归类”大筐），这里的 catch 接不住。</p>
     */
    public ParentAccount register(String username, String password) {
        String passwordHash = passwordEncoder.encode(password);
        try {
            long id = parentAccountRepository.insert(username, passwordHash);
            return new ParentAccount(id, username, passwordHash);
        } catch (DuplicateKeyException e) {
            throw new BizException("用户名已被注册");
        }
    }

    /**
     * 家长登录：校验通过返回家长 id。
     *
     * <p>错误文案不区分“用户名不存在”和“密码不对”——分开说等于帮探测者
     * 免费枚举出哪些用户名注册过（撞库的前置情报）。</p>
     */
    public long login(String username, String password) {
        return parentAccountRepository.findByUsername(username)
                .filter(account -> passwordEncoder.matches(password, account.passwordHash()))
                .map(ParentAccount::id)
                .orElseThrow(() -> new BizException("用户名或密码不对"));
    }
}
