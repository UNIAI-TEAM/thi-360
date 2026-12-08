package vn.unicom.thi360.identity;
import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.beans.factory.config.AutowireCapableBeanFactory;
/** Test-only provider in the private TRACE producer composition; no session material crosses this interface. */
public interface JournalTraceSeed {
    JsonNode produce(AutowireCapableBeanFactory fixtures) throws Exception;
}
