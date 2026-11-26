package com.customization.oaones.messagesend;

import org.apache.ibatis.type.JdbcType;
import org.apache.ibatis.type.StringTypeHandler;

import java.io.StringReader;
import java.sql.PreparedStatement;
import java.sql.SQLException;

public final class NoticeNTextTypeHandler extends StringTypeHandler {
    @Override
    public void setNonNullParameter(PreparedStatement statement, int index, String value, JdbcType jdbcType)
            throws SQLException {
        statement.setNCharacterStream(index, new StringReader(value), value.length());
    }
}
