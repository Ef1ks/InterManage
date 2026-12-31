package com.intermanage.backend.chat.mapper;

import java.time.Instant;
import java.util.List;

import org.mapstruct.Mapper;
import org.mapstruct.Mapping;

import com.intermanage.backend.auth.entity.AppUser;
import com.intermanage.backend.chat.dto.ChatDtos;
import com.intermanage.backend.chat.entity.ChatConversation;
import com.intermanage.backend.chat.entity.ChatMessage;
import com.intermanage.backend.chat.repository.ChatAttachmentRepository;

@Mapper
public interface ChatMapper {

    @Mapping(target = "id", source = "user.id")
    @Mapping(target = "name", source = "user.displayName")
    ChatDtos.Person toPerson(AppUser user, String avatarUrl);

    @Mapping(target = "id", source = "conversation.id")
    @Mapping(target = "kind", source = "conversation.kind")
    @Mapping(target = "storeId", source = "conversation.store.id")
    @Mapping(target = "storeNumber", source = "conversation.store.number")
    @Mapping(target = "storeName", source = "conversation.store.name")
    @Mapping(target = "name", source = "conversation.name")
    @Mapping(target = "lastMessageAt", source = "conversation.lastMessageAt")
    @Mapping(target = "adminsOnly", source = "conversation.adminsOnlyPost")
    @Mapping(target = "self", source = "conversation.self")
    ChatDtos.Conversation toConversation(ChatConversation conversation, ChatDtos.Person peer, int memberCount,
            ChatDtos.LastMessage lastMessage, long unread, long unreadMentions, boolean local, boolean canManage,
            boolean canEdit, String logoUrl, boolean pinned, boolean archived, boolean markedUnread, boolean canPost);

    @Mapping(target = "id", source = "message.id")
    @Mapping(target = "authorId", source = "message.author.id")
    @Mapping(target = "authorName", source = "authorName")
    @Mapping(target = "body", source = "body")
    @Mapping(target = "createdAt", source = "message.createdAt")
    @Mapping(target = "retractedAt", source = "message.retractedAt")
    @Mapping(target = "retractedByName", source = "message.retractedBy.displayName")
    @Mapping(target = "replyTo", source = "replyTo")
    // Odpowiedź też ma „retracted”: bez tego MapStruct brał je z cytowanej wiadomości.
    @Mapping(target = "retracted", source = "retracted")
    @Mapping(target = "clientId", source = "message.clientId")
    @Mapping(target = "contact", source = "contact")
    @Mapping(target = "editedAt", source = "message.editedAt")
    @Mapping(target = "forwarded", source = "message.forwarded")
    @Mapping(target = "system", source = "message.system")
    @Mapping(target = "poll", source = "poll")
    @Mapping(target = "notice", source = "notice")
    ChatDtos.Message toMessage(ChatMessage message, String body, String authorName, String authorAvatarUrl, boolean retracted,
            List<ChatDtos.Attachment> attachments, List<ChatDtos.Mention> mentions, boolean mentionsMe,
            boolean canRetract, boolean canRestore, ChatDtos.Reply replyTo, List<ChatDtos.Reaction> reactions,
            ChatDtos.Person contact, boolean starred, ChatDtos.Poll poll, Instant editableUntil,
            ChatDtos.Notice notice);

    ChatDtos.Attachment toAttachment(ChatAttachmentRepository.Summary summary);
}
