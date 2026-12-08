package cn.litx.showdata.theme;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import org.junit.jupiter.api.Test;
import org.thymeleaf.context.ITemplateContext;
import reactor.test.StepVerifier;

class PageContentResolverTest {

    private final PageContentResolver resolver = new PageContentResolver();

    @Test
    void readsAiPageBuilderHtmlFirst() {
        var context = mock(ITemplateContext.class);
        when(context.getVariable("aiPageBuilder"))
            .thenReturn(new AiPage("<div data-show-data=\"showWorks\"></div>"));

        StepVerifier.create(resolver.resolve(context))
            .expectNext("<div data-show-data=\"showWorks\"></div>")
            .verifyComplete();
    }

    @Test
    void readsSinglePageContent() {
        var context = mock(ITemplateContext.class);
        when(context.getVariable("singlePage"))
            .thenReturn(new SinglePage(new Content("<p>page</p>")));

        StepVerifier.create(resolver.resolve(context))
            .expectNext("<p>page</p>")
            .verifyComplete();
    }

    @Test
    void readsPostContent() {
        var context = mock(ITemplateContext.class);
        when(context.getVariable("post")).thenReturn(new Post(new Content("<p>post</p>")));

        StepVerifier.create(resolver.resolve(context))
            .expectNext("<p>post</p>")
            .verifyComplete();
    }

    @Test
    void readsFlatContentWhenContentIsAlreadyAString() {
        var context = mock(ITemplateContext.class);
        when(context.getVariable("singlePage")).thenReturn(new FlatPage("<p>flat</p>"));

        StepVerifier.create(resolver.resolve(context))
            .expectNext("<p>flat</p>")
            .verifyComplete();
    }

    @Test
    void emptyWhenNoPageVariable() {
        StepVerifier.create(resolver.resolve(mock(ITemplateContext.class)))
            .verifyComplete();
    }

    public static class AiPage {
        private final String html;

        public AiPage(String html) {
            this.html = html;
        }

        public String html() {
            return html;
        }
    }

    public static class Content {
        private final String content;

        public Content(String content) {
            this.content = content;
        }

        public String getContent() {
            return content;
        }
    }

    public static class FlatPage {
        private final String content;

        public FlatPage(String content) {
            this.content = content;
        }

        public String getContent() {
            return content;
        }
    }

    public static class SinglePage {
        private final Content content;

        public SinglePage(Content content) {
            this.content = content;
        }

        public Content getContent() {
            return content;
        }
    }

    public static class Post {
        private final Content content;

        public Post(Content content) {
            this.content = content;
        }

        public Content getContent() {
            return content;
        }
    }
}