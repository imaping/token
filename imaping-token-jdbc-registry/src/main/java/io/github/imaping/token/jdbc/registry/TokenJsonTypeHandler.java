package io.github.imaping.token.jdbc.registry;

import io.github.imaping.token.api.model.Token;
import org.apache.ibatis.type.BaseTypeHandler;
import org.apache.ibatis.type.JdbcType;

import java.sql.CallableStatement;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;

/**
 * 将 {@link Token} 以 JSON 文本形式与数据库列互相转换的 MyBatis 类型处理器.
 *
 * @author imaping-team
 * @since 0.0.1
 */
public class TokenJsonTypeHandler extends BaseTypeHandler<Token> {

    @Override
    public void setNonNullParameter(final PreparedStatement ps,
                                    final int i,
                                    final Token parameter,
                                    final JdbcType jdbcType) throws SQLException {
        ps.setString(i, TokenPayloadCodec.toJson(parameter));
    }

    @Override
    public Token getNullableResult(final ResultSet rs, final String columnName) throws SQLException {
        return TokenPayloadCodec.fromJson(rs.getString(columnName));
    }

    @Override
    public Token getNullableResult(final ResultSet rs, final int columnIndex) throws SQLException {
        return TokenPayloadCodec.fromJson(rs.getString(columnIndex));
    }

    @Override
    public Token getNullableResult(final CallableStatement cs, final int columnIndex) throws SQLException {
        return TokenPayloadCodec.fromJson(cs.getString(columnIndex));
    }
}
