package com.customization.oaones.messagesend;

import org.apache.ibatis.annotations.Param;

import java.util.List;
import java.util.Map;
import java.util.Set;

interface NoticeMapper {
    List<NoticeTypes.Option> publicNoticeTypes(@Param("boxId") int boxId);

    List<NoticePageScope.Workflow> workflows(@Param("keyword") String keyword, @Param("id") Integer id);

    NoticePageScope.Workflow workflow(@Param("id") int id);

    List<NoticeStore.Notice> adminList(@Param("scopes") Set<Long> scopes, @Param("keyword") String keyword,
                                       @Param("type") int type,
                                       @Param("publication") NoticeStore.PublicationFilter publication,
                                       @Param("cursor") NoticeSupport.Cursor cursor, @Param("limit") int limit);

    long adminCount(@Param("keyword") String keyword, @Param("type") int type,
                    @Param("publication") NoticeStore.PublicationFilter publication);

    List<NoticeStore.Notice> adminPage(@Param("keyword") String keyword, @Param("type") int type,
                                       @Param("publication") NoticeStore.PublicationFilter publication,
                                       @Param("offset") long offset, @Param("limit") int limit);

    List<NoticeStore.Candidate> candidates(@Param("userId") int userId, @Param("reminder") boolean reminder,
                                          @Param("recurring") Boolean recurring, @Param("unreadOnly") boolean unreadOnly,
                                          @Param("now") long now,
                                          @Param("keyword") String keyword, @Param("type") int type,
                                          @Param("cursor") NoticeSupport.Cursor cursor, @Param("limit") int limit,
                                          @Param("scopeAvailable") boolean scopeAvailable,
                                          @Param("scopedOnly") boolean scopedOnly);

    List<NoticeStore.Notice> metadata(@Param("ids") Set<Long> ids);

    NoticeStore.Notice find(@Param("id") long id, @Param("userId") int userId);

    String body(@Param("id") long id, @Param("version") long version);

    long allocateNoticeId();

    int insertNotice(Map<String, Object> fields);

    int updateNotice(Map<String, Object> fields);

    int transitionNotice(Map<String, Object> fields);

    int insertRead(@Param("id") long id, @Param("version") long version,
                   @Param("userId") int userId, @Param("now") long now, @Param("popup") boolean popup);

    int updateRead(@Param("id") long id, @Param("version") long version,
                   @Param("userId") int userId, @Param("now") long now, @Param("popup") boolean popup);

    int clearPopupReads(@Param("id") long id, @Param("version") long version, @Param("users") Set<Long> users);

    NoticeRangeUtil.Subject subject(@Param("id") int id);

    List<NoticeRangeUtil.RoleGrant> roles(@Param("users") Set<Long> users, @Param("roles") Set<Long> roles);

    List<NoticeRangeUtil.Recipient> reportRecipients(@Param("noticeId") long noticeId, @Param("channel") int channel,
            @Param("cycle") long cycle, @Param("afterId") int afterId, @Param("limit") int limit,
            @Param("users") Set<Long> users);

    List<NoticeRangeUtil.Choice> organizations(@Param("kind") String kind);

    List<NoticeRangeUtil.Choice> selected(@Param("kind") String kind, @Param("ids") Set<Long> ids);

    List<NoticeRangeUtil.Choice> searchChoices(@Param("kind") String kind, @Param("companies") Set<Long> companies,
                                               @Param("department") long department,
                                               @Param("keyword") String keyword, @Param("keywordId") Long keywordId,
                                               @Param("grantColumn") String grantColumn, @Param("grants") Set<Long> grants,
                                               @Param("limit") int limit);

    List<NoticeDelivery.MessageCategory> messageCategories();

    List<String> customMessageSources();

    List<NoticeStore.Notice> deliveryNotices(@Param("now") long now, @Param("afterId") long afterId,
                                             @Param("limit") int limit);

    List<NoticeRangeUtil.Recipient> deliveryRecipients(@Param("id") long id, @Param("channel") int channel,
            @Param("cycle") long cycle, @Param("now") long now, @Param("afterId") int afterId,
            @Param("limit") int limit);

    int insertDelivery(Map<String, Object> fields);

    int claimDelivery(Map<String, Object> fields);

    int finishDelivery(Map<String, Object> fields);

    int requeueDelivery(Map<String, Object> fields);
}
