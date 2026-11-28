package net.ooder.bpm.client.ct;

import net.ooder.annotation.EsbBeanAnnotation;
import net.ooder.bpm.engine.BPMException;
import net.ooder.bpm.engine.WorkflowClientService;
import net.ooder.common.ContextType;
import net.ooder.common.JDSException;
import net.ooder.common.expression.function.AbstractFunction;
import net.ooder.server.JDSClientService;

@EsbBeanAnnotation(id = "BPMC", expressionArr = "GetCTBPMClient($JDSC)", dataType = ContextType.Action)
public class GetCTBPMClient extends AbstractFunction {

    public WorkflowClientService perform(JDSClientService clientService) throws JDSException {
        if (clientService == null) {
            throw new BPMException("session失效,请重新登录！", BPMException.NOTLOGINEDERROR);
        }
        WorkflowClientService workflowClientService = null;
        try {
            workflowClientService = BPMClientFactory.getWorkflowClient(clientService);
        } catch (JDSException e) {
            throw new RuntimeException(e);
        }
        return workflowClientService;
    }
}

