/*
 * @(#) EE_APIPX_WaitingCnx_Linux.java
 */

package esa.sle.impl.api.apipx.pxcs;

import java.io.IOException;
import java.time.Duration;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketException;
import java.util.ArrayList;
import java.util.List;
import java.lang.System.Logger.Level;
import java.lang.System.Logger;

import ccsds.sle.api.isle.exception.HRESULT;
import esa.sle.impl.ifs.gen.EE_Threads;

public class EE_APIPX_WaitingCnx
{
    private static final Logger LOG = System.getLogger(EE_APIPX_WaitingCnx.class.getName());

    private final String ipcAddress;

    private final boolean isDfl;

    private final List<EE_APIPX_Link> eeAPIPXLink;

    private ServerSocket serverSocket;

    private ConnAcceptingThread connAccTh;

    private boolean useNagleFlag;

    private final String instanceId;

    /** How long shutdown waits for the receiving thread of each link it disconnected. */
    private static final Duration LINK_THREAD_END = Duration.ofSeconds(5);

    public EE_APIPX_WaitingCnx(String instanceKey, String ipcAddress, boolean isDfl)
    {
    	this.instanceId = instanceKey;
        this.ipcAddress = ipcAddress;
        this.isDfl = isDfl;
        this.eeAPIPXLink = new ArrayList<EE_APIPX_Link>();
        this.serverSocket = null;
        this.useNagleFlag = false;
    }

    public synchronized HRESULT start()
    {
        HRESULT res = HRESULT.E_FAIL;

        if (this.serverSocket != null)
        {
            return HRESULT.E_FAIL;
        }

        // create and bind the socket
        res = servListen();

        if (res == HRESULT.S_OK)
        {
            // create and start the Connection Acceptance Thread
            this.connAccTh = new ConnAcceptingThread();
            this.connAccTh.start();
        }
        else
        {
            return HRESULT.E_FAIL;
        }

        return HRESULT.S_OK;
    }

    public void shutdown()
    {
        terminateThread();

        try
        {
            this.serverSocket.close();
        }
        catch (IOException e)
        {
            LOG.log(Level.DEBUG, "IOException ", e);
        }
    }

    private HRESULT servListen()
    {
        try
        {
            this.serverSocket = new ServerSocket(Integer.parseInt(this.ipcAddress));
        }
        catch (IOException e)
        {
            LOG.log(Level.ERROR, "Cannot create and bind the server socket: " + e.getMessage(), e);
            return HRESULT.E_FAIL;
        }

        return HRESULT.S_OK;
    }

    public HRESULT waitMsg()
    {
        cleanLink(false);
        Socket socket = null;
        try
        {
            socket = this.serverSocket.accept();
        }
        catch (IOException e)
        {
            if (this.connAccTh.isRunning)
            {
                LOG.log(Level.ERROR, "Cannot accept connection: " + e.getMessage(), e);
            }
            return HRESULT.E_FAIL;
        }

        if (!this.useNagleFlag)
        {
            // disable the NAGLE Algorithm
            try
            {
                socket.setTcpNoDelay(false);
                if (LOG.isLoggable(Level.TRACE))
                {
                    LOG.log(Level.TRACE, "***** NAGLE ALGORITHM DISABLED");
                }
            }
            catch (SocketException e)
            {
                if (LOG.isLoggable(Level.TRACE))
                {
                    LOG.log(Level.TRACE, "***** Cannot disable Nagle algorithm", e);
                }
                return HRESULT.E_FAIL;
            }
        }

        // a socket is connected, create a link
        EE_APIPX_Link pLink = new EE_APIPX_Link(this.instanceId, socket, this.isDfl);
        synchronized (this)
        {
            // add the link to the list
            this.eeAPIPXLink.add(pLink);
        }
        // create the waiting thread message
        pLink.waitMsg();

        return HRESULT.S_OK;
    }

    public synchronized void cleanLink(boolean forceClose)
    {
        if (forceClose)
        {
            // force the links to be closed, and wait for their receiving threads, so that nothing
            // of a link runs after the communication server shut down (P3.2)
            this.eeAPIPXLink.forEach(EE_APIPX_Link::disconnect);
            try
            {
                for (EE_APIPX_Link link : this.eeAPIPXLink)
                {
                    link.awaitReceivingEnd(LINK_THREAD_END);
                }
            }
            catch (InterruptedException e)
            {
                Thread.currentThread().interrupt();
            }
            this.eeAPIPXLink.clear();
            return;
        }
        // a closed link stays until its receiving thread has seen the close
        this.eeAPIPXLink.removeIf(link -> link.isClosed() && link.receivingEnded());
    }

    private void terminateThread()
    {
        this.connAccTh.stopRunning();
    }

    public void setUseNagleFlag(boolean useNagleFlag)
    {
        this.useNagleFlag = useNagleFlag;
    }


    private class ConnAcceptingThread implements Runnable
    {
        private volatile boolean isRunning;

        private final Thread thread = EE_Threads.newThread("SLE EE_APIPX_WaitingCnx.ConnAcceptingThread", this);

        /** Starts the task on its thread. */
        public void start()
        {
            this.thread.start();
        }


        public ConnAcceptingThread()
        {
            this.isRunning = true;
        }

        @Override
        public void run()
        {
            HRESULT res = HRESULT.S_OK;

            // waits for incoming connections
            while (this.isRunning && res == HRESULT.S_OK)
            {
                res = waitMsg();
            }

            cleanLink(true);
        }

        public void stopRunning()
        {
            this.isRunning = false;
        }
    }
}
