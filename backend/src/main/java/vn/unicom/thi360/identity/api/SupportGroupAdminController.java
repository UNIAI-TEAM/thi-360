package vn.unicom.thi360.identity.api;

import java.util.List;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/admin/support/groups")
public class SupportGroupAdminController {

    @GetMapping
    public List<SupportGroupView> listSupportGroups() {
        return List.of();
    }
}
