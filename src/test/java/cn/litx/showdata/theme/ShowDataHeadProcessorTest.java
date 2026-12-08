package cn.litx.showdata.theme;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.thymeleaf.context.ITemplateContext;
import org.thymeleaf.model.IModel;
import org.thymeleaf.model.IModelFactory;
import org.thymeleaf.model.IText;
import org.thymeleaf.processor.element.IElementModelStructureHandler;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

class ShowDataHeadProcessorTest {

    @Test
    void appendsPayloadScriptToHead() {
        var contentResolver = mock(PageContentResolver.class);
        var payloadService = mock(ShowDataPayloadService.class);
        var context = mock(ITemplateContext.class);
        var model = mock(IModel.class);
        var factory = mock(IModelFactory.class);
        var text = mock(IText.class);
        var handler = mock(IElementModelStructureHandler.class);

        when(contentResolver.resolve(context))
            .thenReturn(Mono.just("<div data-show-data=\"showWorks\"></div>"));
        when(payloadService.buildPayload(anyString())).thenReturn(Mono.just("{\"showWorks\":{}}"));
        when(context.getModelFactory()).thenReturn(factory);
        when(factory.createText(anyString())).thenReturn(text);

        var processor = new ShowDataHeadProcessor(contentResolver, payloadService);
        StepVerifier.create(processor.process(context, model, handler)).verifyComplete();

        verify(model).add(text);
        var captor = ArgumentCaptor.forClass(String.class);
        verify(factory).createText(captor.capture());
        assertThat(captor.getValue())
            .contains("id=\"show-data-payload\"")
            .contains("{\"showWorks\":{}}");
    }

    @Test
    void doesNotTouchHeadWhenPageHasNoContent() {
        var contentResolver = mock(PageContentResolver.class);
        var payloadService = mock(ShowDataPayloadService.class);
        var context = mock(ITemplateContext.class);
        var model = mock(IModel.class);
        var handler = mock(IElementModelStructureHandler.class);

        when(contentResolver.resolve(context)).thenReturn(Mono.empty());

        var processor = new ShowDataHeadProcessor(contentResolver, payloadService);
        StepVerifier.create(processor.process(context, model, handler)).verifyComplete();
        verifyNoInteractions(model, payloadService);
    }
}