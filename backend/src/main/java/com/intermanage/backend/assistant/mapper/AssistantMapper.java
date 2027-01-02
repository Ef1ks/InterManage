package com.intermanage.backend.assistant.mapper;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

import org.mapstruct.Mapper;
import org.mapstruct.Mapping;

import com.intermanage.backend.assistant.component.AssistantArticles;
import com.intermanage.backend.assistant.dto.AssistantArticle;
import com.intermanage.backend.assistant.dto.AssistantArticleProposal;
import com.intermanage.backend.assistant.dto.AssistantChoice;
import com.intermanage.backend.assistant.dto.AssistantCodeProposal;
import com.intermanage.backend.assistant.dto.AssistantConversationResponse;
import com.intermanage.backend.assistant.dto.AssistantConversationSummary;
import com.intermanage.backend.assistant.dto.AssistantDeleteProposal;
import com.intermanage.backend.assistant.dto.AssistantFile;
import com.intermanage.backend.assistant.dto.AssistantMessageResponse;
import com.intermanage.backend.assistant.dto.AssistantPluProposal;
import com.intermanage.backend.assistant.dto.AssistantPromoProposal;
import com.intermanage.backend.assistant.dto.AssistantProtocolProposal;
import com.intermanage.backend.assistant.dto.AssistantReport;
import com.intermanage.backend.assistant.dto.AssistantSaleFixProposal;
import com.intermanage.backend.assistant.dto.AssistantTable;
import com.intermanage.backend.assistant.dto.AssistantToolCall;
import com.intermanage.backend.assistant.dto.AssistantTransferNotes;
import com.intermanage.backend.assistant.dto.AssistantTransferProposal;
import com.intermanage.backend.assistant.dto.AssistantWebResult;
import com.intermanage.backend.assistant.entity.AssistantConversation;
import com.intermanage.backend.assistant.entity.AssistantMessage;
import com.intermanage.backend.sales.dto.SalesArticleResponse;

@Mapper
public interface AssistantMapper {

    AssistantConversationSummary toSummary(AssistantConversation conversation);

    @Mapping(target = "id", source = "conversation.id")
    @Mapping(target = "title", source = "conversation.title")
    @Mapping(target = "messages", source = "messages")
    AssistantConversationResponse toConversation(AssistantConversation conversation,
            List<AssistantMessageResponse> messages);

    @Mapping(target = "id", source = "message.id")
    @Mapping(target = "role", source = "message.role")
    @Mapping(target = "content", source = "message.content")
    @Mapping(target = "totalTokens", source = "message.totalTokens")
    @Mapping(target = "createdAt", source = "message.createdAt")
    @Mapping(target = "articles", source = "articles")
    @Mapping(target = "toolCalls", source = "toolCalls")
    @Mapping(target = "photos", source = "photos")
    @Mapping(target = "documents", source = "documents")
    @Mapping(target = "files", source = "files")
    @Mapping(target = "codeProposals", source = "codeProposals")
    @Mapping(target = "articleProposals", source = "articleProposals")
    @Mapping(target = "pluProposals", source = "pluProposals")
    @Mapping(target = "promoProposals", source = "promoProposals")
    @Mapping(target = "saleFixProposals", source = "saleFixProposals")
    @Mapping(target = "transferProposals", source = "transferProposals")
    @Mapping(target = "deleteProposals", source = "deleteProposals")
    @Mapping(target = "protocolProposals", source = "protocolProposals")
    @Mapping(target = "transferNotes", source = "transferNotes")
    @Mapping(target = "choice", source = "choice")
    @Mapping(target = "answered", source = "message.answered")
    @Mapping(target = "reports", source = "reports")
    @Mapping(target = "tables", source = "tables")
    @Mapping(target = "webResults", source = "webResults")
    AssistantMessageResponse toMessage(AssistantMessage message, List<UUID> photos, List<UUID> documents,
            List<AssistantFile> files, List<AssistantArticle> articles,
            List<AssistantCodeProposal> codeProposals, List<AssistantArticleProposal> articleProposals,
            List<AssistantPluProposal> pluProposals, List<AssistantPromoProposal> promoProposals,
            List<AssistantSaleFixProposal> saleFixProposals, List<AssistantTransferProposal> transferProposals,
            List<AssistantDeleteProposal> deleteProposals, List<AssistantProtocolProposal> protocolProposals,
            AssistantTransferNotes transferNotes, AssistantChoice choice, List<AssistantReport> reports,
            List<AssistantTable> tables, List<AssistantWebResult> webResults, List<AssistantToolCall> toolCalls);

    @Mapping(target = "itm8", source = "article.itm8")
    @Mapping(target = "ean", source = "article.ean")
    @Mapping(target = "name", source = "article.name")
    @Mapping(target = "brand", source = "article.brand")
    @Mapping(target = "unit", source = "article.unit")
    @Mapping(target = "active", source = "article.active")
    @Mapping(target = "stock", source = "article.stock")
    @Mapping(target = "rotation", source = "article.rotation")
    @Mapping(target = "caseSize", source = "facts.caseSize")
    @Mapping(target = "salePrice", source = "article.salePrice")
    @Mapping(target = "purchasePrice", source = "article.purchasePrice")
    @Mapping(target = "vatPercent", source = "article.vatPercent")
    @Mapping(target = "promoPrice", source = "article.promoPrice")
    @Mapping(target = "promoFrom", source = "article.promoFrom")
    @Mapping(target = "promoTo", source = "article.promoTo")
    @Mapping(target = "cadencier", source = "article.cadencier")
    @Mapping(target = "reportGeneratedAt", source = "article.reportGeneratedAt")
    @Mapping(target = "nomenclature", source = "nomenclature")
    @Mapping(target = "marginPercent", source = "marginPercent")
    @Mapping(target = "suppliers", source = "facts.suppliers")
    @Mapping(target = "leafletPromotion", source = "facts.leafletPromotion")
    @Mapping(target = "tillPromotion", source = "facts.tillPromotion")
    @Mapping(target = "losses", source = "losses")
    @Mapping(target = "store", source = "store")
    @Mapping(target = "pluCode", source = "facts.plu.pluCode")
    @Mapping(target = "scaleCode", source = "facts.plu.scaleEan")
    AssistantArticle toArticle(SalesArticleResponse article, String nomenclature, BigDecimal marginPercent,
            AssistantArticles.Facts facts, List<AssistantArticle.Loss> losses, AssistantArticle.Store store);
}
