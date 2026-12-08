package policyfixture;

import jakarta.servlet.Filter;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.*;
import vn.unicom.thi360.identity.FixtureClient;
import vn.unicom.thi360.identity.application.*;
import vn.unicom.thi360.identity.infrastructure.UserAccountRepository;
import vn.unicom.thi360.shared.security.*;

/** Reuse the isolated WEB issuer only on its own cookie transport. Mobile proofs reach the
 * standard verifier unchanged and cannot obtain a WEB presentation. No production registration. */
@Configuration(proxyBeanMethods=false)
public class NativeWebPeer {
    final PrivateApi web=new PrivateApi();
    @Bean FixtureClient webClient()throws Exception{return web.privateWeb();}
    @Bean ClientAuthority webAuthority(FixtureClient c){return web.privateAuthority(c);}
    @Bean FilterRegistrationBean<Filter> webIngress(FixtureClient c, ClientChallenges challenges,UserAccountRepository users,SessionStore sessions,TwoIssuerJwtDecoder decoder){
        var reg=web.privateIngress(c,challenges,users,sessions,decoder);var webOnly=reg.getFilter();
        reg.setFilter((raw,res,chain)->{
            var r=(HttpServletRequest)raw;
            if(r.getHeader("Authorization")!=null || r.getRequestURI().startsWith("/api/v1/auth/mobile/"))chain.doFilter(raw,res);
            else webOnly.doFilter(raw,res,chain);
        });
        return reg;
    }
}
