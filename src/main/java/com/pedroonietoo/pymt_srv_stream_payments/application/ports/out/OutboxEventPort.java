package com.pedroonietoo.pymt_srv_stream_payments.application.ports.out;

import com.pedroonietoo.pymt_srv_stream_payments.application.events.EventEnvelope;

public interface OutboxEventPort {

    void saveEvent(EventEnvelope<?> event);
}
