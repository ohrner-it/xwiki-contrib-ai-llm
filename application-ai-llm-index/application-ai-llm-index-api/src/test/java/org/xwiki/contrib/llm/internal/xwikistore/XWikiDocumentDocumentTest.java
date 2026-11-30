/*
 * See the NOTICE file distributed with this work for additional
 * information regarding copyright ownership.
 *
 * This is free software; you can redistribute it and/or modify it
 * under the terms of the GNU Lesser General Public License as
 * published by the Free Software Foundation; either version 2.1 of
 * the License, or (at your option) any later version.
 *
 * This software is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU
 * Lesser General Public License for more details.
 *
 * You should have received a copy of the GNU Lesser General Public
 * License along with this software; if not, write to the Free
 * Software Foundation, Inc., 51 Franklin St, Fifth Floor, Boston, MA
 * 02110-1301 USA, or see the FSF site: http://www.fsf.org.
 */
package org.xwiki.contrib.llm.internal.xwikistore;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Stream;

import javax.inject.Provider;

import org.apache.commons.io.IOUtils;
import org.apache.commons.lang3.LocaleUtils;
import org.apache.commons.lang3.function.FailableConsumer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.xwiki.contrib.llm.IndexException;
import org.xwiki.contrib.llm.internal.IndexTextRenderer;
import org.xwiki.contrib.llm.internal.IndexableXDOMNormalizer;
import org.xwiki.localization.ContextualLocalizationManager;
import org.xwiki.mail.GeneralMailConfiguration;
import org.xwiki.model.reference.DocumentReference;
import org.xwiki.rendering.block.ImageBlock;
import org.xwiki.rendering.block.ParagraphBlock;
import org.xwiki.rendering.block.WordBlock;
import org.xwiki.rendering.block.XDOM;
import org.xwiki.rendering.listener.reference.ResourceReference;
import org.xwiki.rendering.listener.reference.ResourceType;
import org.xwiki.rendering.parser.ContentParser;
import org.xwiki.rendering.syntax.Syntax;
import org.xwiki.test.annotation.ComponentList;
import org.xwiki.test.junit5.mockito.ComponentTest;
import org.xwiki.test.junit5.mockito.InjectComponentManager;
import org.xwiki.test.junit5.mockito.InjectMockComponents;
import org.xwiki.test.junit5.mockito.MockComponent;
import org.xwiki.test.mockito.MockitoComponentManager;

import com.xpn.xwiki.XWikiContext;
import com.xpn.xwiki.XWikiException;
import com.xpn.xwiki.doc.XWikiAttachment;
import com.xpn.xwiki.doc.XWikiDocument;
import com.xpn.xwiki.objects.BaseObject;
import com.xpn.xwiki.objects.classes.BaseClass;
import com.xpn.xwiki.objects.classes.EmailClass;
import com.xpn.xwiki.objects.classes.PasswordClass;
import com.xpn.xwiki.objects.classes.PropertyClass;
import com.xpn.xwiki.objects.classes.TextAreaClass;
import com.xpn.xwiki.test.reference.ReferenceComponentList;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Unit test for {@link XWikiDocumentDocument}.
 *
 * @version $Id$
 */
@ComponentTest
@ReferenceComponentList
@ComponentList({ IndexTextRenderer.class, XWikiDocumentIndexableXDOMBuilder.class, XWikiDocumentAttachmentTexts.class })
class XWikiDocumentDocumentTest
{
    private static final String COLLECTION = "mycollection";

    private static final DocumentReference DOCUMENT_REFERENCE =
        new DocumentReference("mywiki", List.of("AI", "Documents"), "MyDocument", Locale.FRENCH);

    @InjectMockComponents
    private XWikiDocumentDocument xWikiDocumentDocument;

    @MockComponent
    private ContextualLocalizationManager localizationManager;

    @MockComponent
    private GeneralMailConfiguration generalMailConfiguration;

    @MockComponent
    private IndexableXDOMNormalizer normalizer;

    @MockComponent
    private ContentParser contentParser;

    @MockComponent
    private XWikiDocumentStoreHelper storeHelper;

    @MockComponent
    private Provider<XWikiContext> contextProvider;

    @InjectComponentManager
    private MockitoComponentManager componentManager;

    @Mock
    private XWikiContext context;

    @Mock
    private XWikiDocument xWikiDocument;

    @BeforeEach
    void setUp()
    {
        this.xWikiDocumentDocument.initialize(COLLECTION, this.xWikiDocument);
        when(this.xWikiDocument.getDocumentReferenceWithLocale()).thenReturn(DOCUMENT_REFERENCE);
        when(this.xWikiDocument.getDocumentReference()).thenReturn(DOCUMENT_REFERENCE.withoutLocale());
        when(this.localizationManager.getTranslationPlain(eq("aiLLM.index.objectHeading"), any()))
            .then(invocation -> {
                String parameter = invocation.getArgument(1);
                return "Metadata of Type %s".formatted(parameter);
            });
    }

    /**
     * Stub the title, content and syntax of the document so that the object part of the content is the only
     * variable part.
     *
     * @return the expected prefix of the content
     */
    private String setUpContentWithObjects()
    {
        when(this.xWikiDocument.getContent()).thenReturn("XObjects content");
        when(this.xWikiDocument.getSyntax()).thenReturn(Syntax.XWIKI_2_1);
        when(this.xWikiDocument.getRenderedTitle(eq(Syntax.XWIKI_2_1), any())).thenReturn("XObjects Title");
        return """
            = XObjects Title =

            XObjects content""";
    }

    private BaseObject mockObject(DocumentReference classReference, BaseClass baseClass)
    {
        BaseObject xObject = mock();
        when(xObject.getDocumentReference()).thenReturn(new DocumentReference("mywiki", "AI", "Doc"));
        when(xObject.getXClassReference()).thenReturn(classReference);
        when(xObject.getXClass(any())).thenReturn(baseClass);
        return xObject;
    }

    private BaseObject mockObject(BaseClass baseClass)
    {
        return mockObject(new DocumentReference("mywiki", "AI", "XClass"), baseClass);
    }

    private static BaseClass mockClass(List<PropertyClass> properties)
    {
        BaseClass baseClass = mock();
        when(baseClass.getFieldList()).thenReturn(properties);
        return baseClass;
    }

    private static PropertyClass mockProperty(BaseObject xObject, String propertyName, PropertyClass propertyClass)
    {
        when(propertyClass.getTranslatedPrettyName(any())).thenReturn("Property " + propertyName);
        when(propertyClass.getName()).thenReturn(propertyName);
        when(xObject.getStringValue(propertyName)).thenReturn(propertyName + "Value");
        when(xObject.safeget(propertyName)).thenReturn(mock());
        return propertyClass;
    }

    private static PropertyClass mockProperty(BaseObject xObject, String propertyName)
    {
        return mockProperty(xObject, propertyName, mock(PropertyClass.class));
    }

    private static PropertyClass mockProperty(BaseObject xObject, String propertyName, String classType)
    {
        PropertyClass propertyClass = mockProperty(xObject, propertyName);
        when(propertyClass.getClassType()).thenReturn(classType);
        return propertyClass;
    }

    private void setObjects(BaseObject... xObjects)
    {
        when(this.xWikiDocument.getXObjects()).thenReturn(Map.of(mock(), Arrays.asList(xObjects)));
    }

    @Test
    void initializeTwiceFails()
    {
        assertThrows(IllegalStateException.class,
            () -> this.xWikiDocumentDocument.initialize(COLLECTION, this.xWikiDocument));
    }

    @Test
    void getID()
    {
        assertEquals("mywiki:AI.Documents.MyDocument;fr", this.xWikiDocumentDocument.getID());
    }

    @Test
    void getTitle()
    {
        String title = "My Document";
        when(this.xWikiDocument.getRenderedTitle(eq(Syntax.PLAIN_1_0), any())).thenReturn(title);
        assertEquals(title, this.xWikiDocumentDocument.getTitle());
    }

    @Test
    void getLanguage()
    {
        when(this.xWikiDocument.getLocale()).thenReturn(Locale.FRENCH);
        assertEquals("fr", this.xWikiDocumentDocument.getLanguage());
        when(this.xWikiDocument.getLocale()).thenReturn(Locale.ROOT);
        when(this.xWikiDocument.getDefaultLocale()).thenReturn(Locale.GERMAN);
        assertEquals("de", this.xWikiDocumentDocument.getLanguage());
    }

    @Test
    void translationFieldsComeFromTheVersionAndTheStoreHelper() throws Exception
    {
        when(this.xWikiDocument.getLocale()).thenReturn(Locale.GERMAN);
        when(this.storeHelper.getVisibleTranslationLocales(this.xWikiDocument)).thenReturn(List.of(Locale.GERMAN));

        assertTrue(this.xWikiDocumentDocument.isTranslation());
        assertEquals(List.of(Locale.GERMAN), this.xWikiDocumentDocument.getTranslationLocales());
    }

    @Test
    void getURL()
    {
        String url = "https://mywiki/xwiki/bin/view/AI/Documents/MyDocument";
        when(this.xWikiDocument.getExternalURL(eq("view"), any())).thenReturn(url);
        assertEquals(url, this.xWikiDocumentDocument.getURL());
    }

    @Test
    void getURLForTranslationRowPinsTheLanguage()
    {
        String url = "https://mywiki/xwiki/bin/view/AI/Documents/MyDocument?language=fr";
        when(this.xWikiDocument.getLocale()).thenReturn(Locale.FRENCH);
        when(this.xWikiDocument.getExternalURL(eq("view"), eq("language=fr"), any())).thenReturn(url);

        assertEquals(url, this.xWikiDocumentDocument.getURL());
    }

    @Test
    void getURLForDefaultRowCarriesNoLanguageParameter()
    {
        String url = "https://mywiki/xwiki/bin/view/AI/Documents/MyDocument";
        when(this.xWikiDocument.getLocale()).thenReturn(Locale.ROOT);
        when(this.xWikiDocument.getExternalURL(eq("view"), any())).thenReturn(url);

        assertEquals(url, this.xWikiDocumentDocument.getURL());
        verify(this.xWikiDocument, never()).getExternalURL(any(), any(), any());
    }

    @Test
    void getURLEncodesVariantMetacharacters()
    {
        // A validated locale is not a safe URL token: commons-lang3 accepts variant segments carrying URL
        // metacharacters, which must not smuggle extra query parameters into the view URL.
        Locale smuggled = LocaleUtils.toLocale("fr__&");
        String url = "https://mywiki/xwiki/bin/view/AI/Documents/MyDocument?language=fr__%26";
        when(this.xWikiDocument.getLocale()).thenReturn(smuggled);
        when(this.xWikiDocument.getExternalURL(eq("view"), eq("language=fr__%26"), any())).thenReturn(url);

        assertEquals(url, this.xWikiDocumentDocument.getURL());
    }

    @Test
    void getCollection()
    {
        assertEquals(COLLECTION, this.xWikiDocumentDocument.getCollection());
    }

    @ParameterizedTest
    @MethodSource("getMimetypeParameters")
    void getMimetype(Syntax syntax, String expectedMimetype)
    {
        when(this.xWikiDocument.getSyntax()).thenReturn(syntax);
        assertEquals(expectedMimetype, this.xWikiDocumentDocument.getMimetype());
    }

    private static Stream<Arguments> getMimetypeParameters()
    {
        return Stream.of(
            Arguments.of(Syntax.PLAIN_1_0, "text/plain"),
            Arguments.of(Syntax.XHTML_1_0, "text/xhtml"),
            Arguments.of(Syntax.HTML_5_0, "text/html"),
            Arguments.of(Syntax.XWIKI_2_1, "text/xwiki"),
            Arguments.of(Syntax.MARKDOWN_1_0, "text/markdown")
        );
    }

    @Test
    void getContent()
    {
        String content = "My content";
        when(this.xWikiDocument.getContent()).thenReturn(content);
        when(this.xWikiDocument.getSyntax()).thenReturn(Syntax.XWIKI_2_1);
        String title = "My Title";
        when(this.xWikiDocument.getRenderedTitle(eq(Syntax.XWIKI_2_1), any())).thenReturn(title);

        assertEquals("""
            = My Title =
            
            My content""", this.xWikiDocumentDocument.getContent());
    }

    @Test
    void getContentMarkdown()
    {
        String content = "Markdown content";
        when(this.xWikiDocument.getContent()).thenReturn(content);
        when(this.xWikiDocument.getSyntax()).thenReturn(Syntax.MARKDOWN_1_0);
        String title = "Markdown Title";
        when(this.xWikiDocument.getRenderedTitle(eq(Syntax.MARKDOWN_1_0), any())).thenReturn(title);

        assertEquals("""
            # Markdown Title
            
            Markdown content""", this.xWikiDocumentDocument.getContent());
    }

    @Test
    void getContentXObjects()
    {
        String prefix = setUpContentWithObjects();

        List<PropertyClass> properties = new ArrayList<>();
        BaseObject xObject = mockObject(mockClass(properties));
        for (String propertyName : List.of("property1", "property2")) {
            properties.add(mockProperty(xObject, propertyName));
        }
        setObjects(null, xObject);

        assertEquals(prefix + """


            = Metadata of Type AI.XClass =

            == Property property1 ==

            property1Value

            == Property property2 ==

            property2Value""", this.xWikiDocumentDocument.getContent());
    }

    @Test
    void getContentXObjectsSkipsPasswordFields()
    {
        String prefix = setUpContentWithObjects();

        List<PropertyClass> properties = new ArrayList<>();
        BaseObject xObject = mockObject(mockClass(properties));
        properties.add(mockProperty(xObject, "secret", mock(PasswordClass.class)));
        properties.add(mockProperty(xObject, "name"));
        properties.add(mockProperty(xObject, "token", "Password"));
        setObjects(xObject);

        String content = this.xWikiDocumentDocument.getContent();

        assertEquals(prefix + """


            = Metadata of Type AI.XClass =

            == Property name ==

            nameValue""", content);
        assertFalse(content.contains("secretValue"));
        assertFalse(content.contains("tokenValue"));
    }

    @ParameterizedTest
    @ValueSource(booleans = { true, false })
    void getContentXObjectsEmailFieldsFollowObfuscation(boolean obfuscate)
    {
        String prefix = setUpContentWithObjects();
        when(this.generalMailConfiguration.shouldObfuscate()).thenReturn(obfuscate);

        List<PropertyClass> properties = new ArrayList<>();
        BaseObject xObject = mockObject(mockClass(properties));
        properties.add(mockProperty(xObject, "email", mock(EmailClass.class)));
        properties.add(mockProperty(xObject, "contact", "Email"));
        properties.add(mockProperty(xObject, "name"));
        setObjects(xObject);

        String content = this.xWikiDocumentDocument.getContent();

        String emails = """


            == Property email ==

            emailValue

            == Property contact ==

            contactValue""";
        assertEquals(prefix + """


            = Metadata of Type AI.XClass =""" + (obfuscate ? "" : emails) + """


            == Property name ==

            nameValue""", content);
        verify(this.generalMailConfiguration).shouldObfuscate();
    }

    static Stream<DocumentReference> getContentXObjectsSkipsExcludedClasses()
    {
        return Stream.of(new DocumentReference("mywiki", "XWiki", "XWikiRights"),
            new DocumentReference("mywiki", "XWiki", "XWikiGlobalRights"),
            new DocumentReference("mywiki", "XWiki", "XWikiPreferences"),
            new DocumentReference("mywiki", "XWiki", "StyleSheetExtension"),
            new DocumentReference("mywiki", "XWiki", "UIExtensionClass"),
            new DocumentReference("mywiki", "XWiki", "DocumentSheetBinding"),
            new DocumentReference("mywiki", "AppWithinMinutes", "LiveTableClass"),
            new DocumentReference("mywiki", "XWiki", "XWikiGroups"),
            new DocumentReference("mywiki", "Crypto", "PrivateKeyClass"),
            new DocumentReference("mywiki", List.of("XWiki", "Notifications", "Code"), "AutomaticWatchModeClass"),
            new DocumentReference("mywiki", List.of("AI", "Models", "Code"), "ModelsClass"),
            new DocumentReference("mywiki", List.of("AI", "Authorized Applications", "Code"),
                "Authorized ApplicationsClass"));
    }

    @ParameterizedTest
    @MethodSource
    void getContentXObjectsSkipsExcludedClasses(DocumentReference classReference)
    {
        String prefix = setUpContentWithObjects();

        List<PropertyClass> properties = new ArrayList<>();
        BaseClass baseClass = mockClass(properties);
        BaseObject xObject = mockObject(classReference, baseClass);
        properties.add(mockProperty(xObject, "users"));
        setObjects(xObject);

        assertEquals(prefix, this.xWikiDocumentDocument.getContent());
        verify(xObject, never()).getXClass(any());
        verify(xObject, never()).getStringValue(any());
    }

    @ParameterizedTest
    @ValueSource(strings = { "XWikiComments", "TagClass", "XWikiUsers" })
    void getContentXObjectsIndexesContentClassesOfThePlatform(String className)
    {
        String prefix = setUpContentWithObjects();

        List<PropertyClass> properties = new ArrayList<>();
        BaseClass baseClass = mockClass(properties);
        BaseObject xObject = mockObject(new DocumentReference("mywiki", "XWiki", className), baseClass);
        properties.add(mockProperty(xObject, "comment"));
        setObjects(xObject);

        assertEquals(prefix + """


            = Metadata of Type XWiki.%s =

            == Property comment ==

            commentValue""".formatted(className), this.xWikiDocumentDocument.getContent());
    }

    @Test
    void getContentXObjectsSkipsObjectWithoutClass()
    {
        String prefix = setUpContentWithObjects();

        BaseObject xObject = mockObject(null);
        when(xObject.getPropertyNames()).thenReturn(new String[] { "secret" });
        when(xObject.getStringValue("secret")).thenReturn("secretValue");
        setObjects(xObject);

        assertEquals(prefix, this.xWikiDocumentDocument.getContent());
        verify(xObject, never()).getStringValue(any());
    }

    @Test
    void getContentXObjectsEmitsNoHeadingWhenOnlyPasswordFields()
    {
        String prefix = setUpContentWithObjects();

        List<PropertyClass> properties = new ArrayList<>();
        BaseObject xObject = mockObject(mockClass(properties));
        properties.add(mockProperty(xObject, "secret", mock(PasswordClass.class)));
        setObjects(xObject);

        assertEquals(prefix, this.xWikiDocumentDocument.getContent());
        verify(this.localizationManager, never()).getTranslationPlain(any(), any());
    }

    @Test
    void getContentXObjectsSkipsPropertiesNotDefinedInClass()
    {
        String prefix = setUpContentWithObjects();

        List<PropertyClass> properties = new ArrayList<>();
        BaseObject xObject = mockObject(mockClass(properties));
        properties.add(mockProperty(xObject, "name"));
        // A value stored on the object without a matching class property.
        when(xObject.getPropertyNames()).thenReturn(new String[] { "name", "stray" });
        when(xObject.getStringValue("stray")).thenReturn("strayValue");
        when(xObject.safeget("stray")).thenReturn(mock());
        setObjects(xObject);

        String content = this.xWikiDocumentDocument.getContent();

        assertEquals(prefix + """


            = Metadata of Type AI.XClass =

            == Property name ==

            nameValue""", content);
        assertFalse(content.contains("strayValue"));
    }

    @Test
    void getContentAttachments() throws XWikiException
    {
        String content = "Attachments content";
        when(this.xWikiDocument.getContent()).thenReturn(content);
        when(this.xWikiDocument.getSyntax()).thenReturn(Syntax.XWIKI_2_1);
        String title = "Attachments Title";
        when(this.xWikiDocument.getRenderedTitle(eq(Syntax.XWIKI_2_1), any())).thenReturn(title);

        List<XWikiAttachment> attachments = new ArrayList<>();
        for (String attachmentNumber : List.of("1", "2")) {
            XWikiAttachment attachment = mock();
            when(attachment.getFilename()).thenReturn("Attachment Filename " + attachmentNumber);
            when(attachment.getContentInputStream(any()))
                .thenReturn(IOUtils.toInputStream("Attachment Content " + attachmentNumber, StandardCharsets.UTF_8));
            attachments.add(attachment);
        }
        when(this.xWikiDocument.getAttachmentList()).thenReturn(attachments);


        assertEquals("""
            = Attachments Title =
            
            Attachments content
            
            == Attachment Filename 1 ==
            
            Attachment Content 1
            
            
            == Attachment Filename 2 ==
            
            Attachment Content 2
            """, this.xWikiDocumentDocument.getContent());
    }

    private record MethodParameter(
        FailableConsumer<XWikiDocumentDocument, IndexException> method,
        String displayName)
    {
        @Override
        public String toString()
        {
            return this.displayName;
        }
    }

    @ParameterizedTest
    @MethodSource("unsupportedMethodsProvider")
    void unsupportedMethodsTest(MethodParameter methodParameter)
    {
        assertThrows(UnsupportedOperationException.class,
            () -> methodParameter.method.accept(this.xWikiDocumentDocument));
    }

    private static Stream<MethodParameter> unsupportedMethodsProvider()
    {
        return Stream.of(
            new MethodParameter(document -> document.setContent(""), "setContent"),
            new MethodParameter(document -> document.setTitle(""), "setTitle"),
            new MethodParameter(document -> document.setLanguage(""), "setLanguage"),
            new MethodParameter(document -> document.setURL(""), "setURL"),
            new MethodParameter(document -> document.setCollection(""), "setCollection"),
            new MethodParameter(document -> document.setMimetype(""), "setMimetype"),
            new MethodParameter(document -> document.setID(""), "setID"),
            new MethodParameter(XWikiDocumentDocument::getXWikiDocument, "getXWikiDocument"),
            new MethodParameter(XWikiDocumentDocument::chunkDocument, "chunkDocument")
        );
    }

    /**
     * Stub the content of the page for {@link XWikiDocumentDocument#getIndexableXDOM()}: a paragraph with the given
     * text.
     *
     * @return the content
     */
    private XDOM setUpIndexableContent(String text)
    {
        XDOM content = new XDOM(List.of(new ParagraphBlock(List.of(new WordBlock(text)))));
        when(this.xWikiDocument.getXDOM()).thenReturn(content);
        when(this.xWikiDocument.getSyntax()).thenReturn(Syntax.XWIKI_2_1);
        when(this.xWikiDocument.getLocale()).thenReturn(Locale.FRENCH);
        when(this.contextProvider.get()).thenReturn(this.context);
        return content;
    }

    private String renderIndexableXDOM() throws Exception
    {
        IndexTextRenderer renderer = this.componentManager.getInstance(IndexTextRenderer.class);
        return renderer.render(this.xWikiDocumentDocument.getIndexableXDOM());
    }

    private static TextAreaClass mockTextArea(String contentType)
    {
        TextAreaClass textArea = mock();
        when(textArea.getContentType()).thenReturn(contentType);
        return textArea;
    }

    @Test
    void getIndexableXDOMContainsTheNormalizedContentTheObjectsAndTheAttachments() throws Exception
    {
        XDOM content = setUpIndexableContent("Page text");
        List<PropertyClass> properties = new ArrayList<>();
        BaseObject xObject = mockObject(mockClass(properties));
        properties.add(mockProperty(xObject, "name"));
        properties.add(mockProperty(xObject, "description", mockTextArea("FullyRenderedText")));
        properties.add(mockProperty(xObject, "notes", mockTextArea("PureText")));
        properties.add(mockProperty(xObject, "script", mockTextArea("VelocityCode")));
        setObjects(xObject);
        XDOM description = new XDOM(List.of(new ParagraphBlock(List.of(new WordBlock("Parsed description")))));
        when(this.contentParser.parse("descriptionValue", Syntax.XWIKI_2_1, DOCUMENT_REFERENCE.withoutLocale()))
            .thenReturn(description);
        XWikiAttachment attachment = mock();
        when(attachment.getFilename()).thenReturn("notes.txt");
        when(attachment.getContentInputStream(any()))
            .thenReturn(IOUtils.toInputStream("Attachment text", StandardCharsets.UTF_8));
        when(this.xWikiDocument.getAttachmentList()).thenReturn(List.of(attachment));

        assertEquals("""
            Page text

            # Metadata of Type AI.XClass

            ## Property name

            nameValue

            ## Property description

            Parsed description

            ## Property notes

            notesValue

            # notes.txt

            Attachment text""", renderIndexableXDOM());
        verify(this.normalizer).normalize(content, Syntax.XWIKI_2_1);
        verify(this.normalizer).normalize(description, Syntax.XWIKI_2_1);
    }

    @Test
    void getIndexableXDOMLeavesOutAnObjectWithOnlyVelocityProperties() throws Exception
    {
        setUpIndexableContent("Page text");
        List<PropertyClass> properties = new ArrayList<>();
        BaseObject xObject = mockObject(mockClass(properties));
        properties.add(mockProperty(xObject, "script", mockTextArea("VelocityWiki")));
        setObjects(xObject);

        assertEquals("Page text", renderIndexableXDOM());
    }

    @Test
    void getIndexableXDOMLeavesOutAPropertyWhoseValueHasNoText() throws Exception
    {
        setUpIndexableContent("Page text");
        List<PropertyClass> properties = new ArrayList<>();
        BaseObject xObject = mockObject(mockClass(properties));
        properties.add(mockProperty(xObject, "poster", mockTextArea("FullyRenderedText")));
        properties.add(mockProperty(xObject, "runtime"));
        setObjects(xObject);
        // An image without alternative text, like [[image:poster.png||width="64"]].
        XDOM poster = new XDOM(List.of(new ParagraphBlock(List.of(
            new ImageBlock(new ResourceReference("poster.png", ResourceType.ATTACHMENT), false,
                Map.of("width", "64"))))));
        when(this.contentParser.parse("posterValue", Syntax.XWIKI_2_1, DOCUMENT_REFERENCE.withoutLocale()))
            .thenReturn(poster);

        assertEquals("""
            Page text

            # Metadata of Type AI.XClass

            ## Property runtime

            runtimeValue""", renderIndexableXDOM());
    }

    @Test
    void getIndexableXDOMIsComputedInTheContextOfThePage() throws Exception
    {
        setUpIndexableContent("Page text");
        XWikiDocument previousDocument = mock();
        when(this.context.getWikiId()).thenReturn("otherwiki");
        when(this.context.getDoc()).thenReturn(previousDocument);
        when(this.context.getLocale()).thenReturn(Locale.GERMAN);

        this.xWikiDocumentDocument.getIndexableXDOM();

        InOrder inOrder = inOrder(this.context, this.normalizer);
        inOrder.verify(this.context).setLocale(Locale.FRENCH);
        inOrder.verify(this.context).setWikiId("mywiki");
        inOrder.verify(this.context).setDoc(this.xWikiDocument);
        inOrder.verify(this.normalizer).normalize(any(), eq(Syntax.XWIKI_2_1));
        inOrder.verify(this.context).setWikiId("otherwiki");
        inOrder.verify(this.context).setDoc(previousDocument);
        inOrder.verify(this.context).setLocale(Locale.GERMAN);
    }

    @Test
    void getIndexableXDOMResolvesObjectHeadingsBeforeSwitchingToTheWikiOfThePage() throws Exception
    {
        setUpIndexableContent("Page text");
        when(this.context.getWikiId()).thenReturn("otherwiki");
        List<PropertyClass> properties = new ArrayList<>();
        BaseObject xObject = mockObject(mockClass(properties));
        properties.add(mockProperty(xObject, "name"));
        setObjects(xObject);

        this.xWikiDocumentDocument.getIndexableXDOM();

        InOrder inOrder = inOrder(this.context, this.localizationManager);
        inOrder.verify(this.context).setLocale(Locale.FRENCH);
        inOrder.verify(this.localizationManager).getTranslationPlain(eq("aiLLM.index.objectHeading"), any());
        inOrder.verify(this.context).setWikiId("mywiki");
    }

    @Test
    void getIndexableXDOMRestoresTheContextWhenItFails()
    {
        setUpIndexableContent("Page text");
        XWikiDocument previousDocument = mock();
        when(this.context.getWikiId()).thenReturn("otherwiki");
        when(this.context.getDoc()).thenReturn(previousDocument);
        when(this.context.getLocale()).thenReturn(Locale.GERMAN);
        doThrow(new IllegalStateException("Failure")).when(this.normalizer).normalize(any(), any());

        assertThrows(IllegalStateException.class, () -> this.xWikiDocumentDocument.getIndexableXDOM());

        verify(this.context).setWikiId("otherwiki");
        verify(this.context).setDoc(previousDocument);
        verify(this.context).setLocale(Locale.GERMAN);
    }

    @Test
    void getBreadcrumbEndsWithThePlainTitle()
    {
        when(this.xWikiDocument.getRenderedTitle(eq(Syntax.PLAIN_1_0), any())).thenReturn("Plain title");
        when(this.storeHelper.getBreadcrumb(DOCUMENT_REFERENCE.withoutLocale(), "Plain title"))
            .thenReturn(List.of("AI", "Documents", "Plain title"));

        assertEquals(List.of("AI", "Documents", "Plain title"), this.xWikiDocumentDocument.getBreadcrumb());
    }
}
